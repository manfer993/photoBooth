package com.manugrafias.photobooth.printer.ipp

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

/** IPP value and delimiter tags (RFC 8010 section 3.5). */
object IppTag {
    const val OPERATION_ATTRIBUTES = 0x01
    const val JOB_ATTRIBUTES = 0x02
    const val END_OF_ATTRIBUTES = 0x03
    const val PRINTER_ATTRIBUTES = 0x04
    const val UNSUPPORTED_ATTRIBUTES = 0x05

    const val INTEGER = 0x21
    const val BOOLEAN = 0x22
    const val ENUM = 0x23
    const val OCTET_STRING = 0x30
    const val DATE_TIME = 0x31
    const val RESOLUTION = 0x32
    const val RANGE_OF_INTEGER = 0x33
    const val BEGIN_COLLECTION = 0x34
    const val TEXT_WITH_LANGUAGE = 0x35
    const val NAME_WITH_LANGUAGE = 0x36
    const val END_COLLECTION = 0x37
    const val TEXT = 0x41
    const val NAME = 0x42
    const val KEYWORD = 0x44
    const val URI = 0x45
    const val CHARSET = 0x47
    const val NATURAL_LANGUAGE = 0x48
    const val MIME_MEDIA_TYPE = 0x49
    const val MEMBER_ATTR_NAME = 0x4A
}

object IppOperation {
    const val PRINT_JOB = 0x0002
    const val GET_JOB_ATTRIBUTES = 0x0009
    const val GET_PRINTER_ATTRIBUTES = 0x000B
}

/** Builds an IPP request body. Attributes are written in the order they are added. */
class IppRequestBuilder(operation: Int, requestId: Int, version: Int = 0x0200) {
    private val bytes = ByteArrayOutputStream()
    private val out = DataOutputStream(bytes)

    init {
        out.writeShort(version)
        out.writeShort(operation)
        out.writeInt(requestId)
        group(IppTag.OPERATION_ATTRIBUTES)
        string(IppTag.CHARSET, "attributes-charset", "utf-8")
        string(IppTag.NATURAL_LANGUAGE, "attributes-natural-language", "en")
    }

    fun group(tag: Int) = apply { out.writeByte(tag) }

    fun string(tag: Int, name: String, vararg values: String) = apply {
        values.forEachIndexed { index, value ->
            writeAttribute(tag, if (index == 0) name else "", value.toByteArray(Charsets.UTF_8))
        }
    }

    fun integer(tag: Int, name: String, value: Int) = apply {
        writeAttribute(tag, name, intBytes(value))
    }

    fun boolean(name: String, value: Boolean) = apply {
        writeAttribute(IppTag.BOOLEAN, name, byteArrayOf(if (value) 1 else 0))
    }

    /** Writes `name` as a collection whose members are produced by [members]. */
    fun collection(name: String, members: CollectionWriter.() -> Unit) = apply {
        writeAttribute(IppTag.BEGIN_COLLECTION, name, ByteArray(0))
        CollectionWriter().members()
        writeAttribute(IppTag.END_COLLECTION, "", ByteArray(0))
    }

    inner class CollectionWriter {
        fun integer(member: String, value: Int) {
            memberName(member)
            writeAttribute(IppTag.INTEGER, "", intBytes(value))
        }

        fun keyword(member: String, value: String) {
            memberName(member)
            writeAttribute(IppTag.KEYWORD, "", value.toByteArray(Charsets.UTF_8))
        }

        fun collection(member: String, members: CollectionWriter.() -> Unit) {
            memberName(member)
            writeAttribute(IppTag.BEGIN_COLLECTION, "", ByteArray(0))
            members()
            writeAttribute(IppTag.END_COLLECTION, "", ByteArray(0))
        }

        private fun memberName(member: String) =
            writeAttribute(IppTag.MEMBER_ATTR_NAME, "", member.toByteArray(Charsets.UTF_8))
    }

    fun build(): ByteArray {
        out.writeByte(IppTag.END_OF_ATTRIBUTES)
        out.flush()
        return bytes.toByteArray()
    }

    private fun writeAttribute(tag: Int, name: String, value: ByteArray) {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        out.writeByte(tag)
        out.writeShort(nameBytes.size)
        out.write(nameBytes)
        out.writeShort(value.size)
        out.write(value)
    }

    private fun intBytes(value: Int) = byteArrayOf(
        (value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte(),
    )
}

/** Parsed IPP response. Values are rendered as strings; collections as `{member=value ...}`. */
class IppResponse(
    val version: Int,
    val statusCode: Int,
    val requestId: Int,
    val groups: List<Pair<Int, Map<String, List<String>>>>,
) {
    val isSuccessful: Boolean get() = statusCode in 0x0000..0x00FF

    fun attributes(groupTag: Int): Map<String, List<String>> =
        groups.filter { it.first == groupTag }.fold(emptyMap()) { acc, group -> acc + group.second }

    fun first(groupTag: Int, name: String): String? = attributes(groupTag)[name]?.firstOrNull()

    companion object {
        fun parse(bytes: ByteArray): IppResponse {
            val input = DataInputStream(bytes.inputStream())
            val version = input.readUnsignedShort()
            val status = input.readUnsignedShort()
            val requestId = input.readInt()
            val groups = mutableListOf<Pair<Int, Map<String, List<String>>>>()
            var current: LinkedHashMap<String, MutableList<String>>? = null
            var currentTag = 0
            var lastName = ""

            fun closeGroup() {
                current?.let { groups += currentTag to it }
            }

            loop@ while (true) {
                val tag = try {
                    input.readUnsignedByte()
                } catch (e: EOFException) {
                    break
                }
                if (tag < 0x10) {
                    closeGroup()
                    if (tag == IppTag.END_OF_ATTRIBUTES) {
                        current = null
                        break@loop
                    }
                    currentTag = tag
                    current = LinkedHashMap()
                    continue
                }
                val name = readString(input)
                val value = readBytes(input)
                val attrName = name.ifEmpty { lastName }
                lastName = attrName
                val rendered = if (tag == IppTag.BEGIN_COLLECTION) readCollection(input) else render(tag, value)
                (current ?: LinkedHashMap<String, MutableList<String>>().also { current = it })
                    .getOrPut(attrName) { mutableListOf() } += rendered
            }
            closeGroup()
            return IppResponse(version, status, requestId, groups)
        }

        private fun readCollection(input: DataInputStream): String {
            val parts = mutableListOf<String>()
            var member = ""
            while (true) {
                val tag = input.readUnsignedByte()
                readString(input)
                val value = readBytes(input)
                when (tag) {
                    IppTag.END_COLLECTION -> return parts.joinToString(" ", "{", "}")
                    IppTag.MEMBER_ATTR_NAME -> member = String(value, Charsets.UTF_8)
                    IppTag.BEGIN_COLLECTION -> parts += "$member=${readCollection(input)}"
                    else -> parts += "$member=${render(tag, value)}"
                }
            }
        }

        private fun readString(input: DataInputStream): String = String(readBytes(input), Charsets.UTF_8)

        private fun readBytes(input: DataInputStream): ByteArray {
            val length = input.readUnsignedShort()
            return ByteArray(length).also { input.readFully(it) }
        }

        private fun int(value: ByteArray, at: Int = 0): Int =
            ((value[at].toInt() and 0xFF) shl 24) or ((value[at + 1].toInt() and 0xFF) shl 16) or
                ((value[at + 2].toInt() and 0xFF) shl 8) or (value[at + 3].toInt() and 0xFF)

        private fun render(tag: Int, value: ByteArray): String = when (tag) {
            IppTag.INTEGER, IppTag.ENUM -> if (value.size >= 4) int(value).toString() else ""
            IppTag.BOOLEAN -> (value.firstOrNull()?.toInt() == 1).toString()
            IppTag.RANGE_OF_INTEGER -> if (value.size >= 8) "${int(value)}-${int(value, 4)}" else ""
            IppTag.RESOLUTION -> if (value.size >= 9) "${int(value)}x${int(value, 4)}${if (value[8].toInt() == 3) "dpi" else "dpcm"}" else ""
            IppTag.DATE_TIME, IppTag.OCTET_STRING -> value.joinToString("") { "%02X".format(it) }
            else -> String(value, Charsets.UTF_8)
        }
    }
}
