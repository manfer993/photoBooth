package com.manugrafias.photobooth.camera.ptp

/**
 * PTP (ISO 15740) operation codes plus the Canon EOS vendor extensions used by the booth.
 * Canon codes follow the names used by libgphoto2 (camlibs/ptp2/ptp.h), the de facto reference.
 */
object PtpOp {
    const val GET_DEVICE_INFO = 0x1001
    const val OPEN_SESSION = 0x1002
    const val CLOSE_SESSION = 0x1003
    const val GET_OBJECT_INFO = 0x1008
    const val GET_OBJECT = 0x1009

    const val EOS_SET_DEVICE_PROP_VALUE_EX = 0x9110
    const val EOS_SET_REMOTE_MODE = 0x9114
    const val EOS_SET_EVENT_MODE = 0x9115
    const val EOS_GET_EVENT = 0x9116
    const val EOS_TRANSFER_COMPLETE = 0x9117
    const val EOS_PC_HDD_CAPACITY = 0x911A
    const val EOS_KEEP_DEVICE_ON = 0x911D
    const val EOS_REMOTE_RELEASE_ON = 0x9128
    const val EOS_REMOTE_RELEASE_OFF = 0x9129
    const val EOS_GET_VIEWFINDER_DATA = 0x9153
    const val EOS_DO_AF = 0x9154
    const val EOS_ZOOM = 0x9158
    const val EOS_ZOOM_POSITION = 0x9159
    const val EOS_AF_CANCEL = 0x9160

    private val names = mapOf(
        GET_DEVICE_INFO to "GetDeviceInfo",
        OPEN_SESSION to "OpenSession",
        CLOSE_SESSION to "CloseSession",
        GET_OBJECT_INFO to "GetObjectInfo",
        GET_OBJECT to "GetObject",
        EOS_SET_DEVICE_PROP_VALUE_EX to "EOS_SetDevicePropValueEx",
        EOS_SET_REMOTE_MODE to "EOS_SetRemoteMode",
        EOS_SET_EVENT_MODE to "EOS_SetEventMode",
        EOS_GET_EVENT to "EOS_GetEvent",
        EOS_TRANSFER_COMPLETE to "EOS_TransferComplete",
        EOS_PC_HDD_CAPACITY to "EOS_PCHDDCapacity",
        EOS_KEEP_DEVICE_ON to "EOS_KeepDeviceOn",
        EOS_REMOTE_RELEASE_ON to "EOS_RemoteReleaseOn",
        EOS_REMOTE_RELEASE_OFF to "EOS_RemoteReleaseOff",
        EOS_GET_VIEWFINDER_DATA to "EOS_GetViewFinderData",
        EOS_DO_AF to "EOS_DoAf",
        EOS_ZOOM to "EOS_Zoom",
        EOS_ZOOM_POSITION to "EOS_ZoomPosition",
        EOS_AF_CANCEL to "EOS_AfCancel",
    )

    fun name(code: Int): String = names[code] ?: hex16(code)
}

object PtpResponseCode {
    const val OK = 0x2001
    const val GENERAL_ERROR = 0x2002
    const val SESSION_NOT_OPEN = 0x2003
    const val DEVICE_BUSY = 0x2019
    const val SESSION_ALREADY_OPEN = 0x201E

    /** Canon: the camera is not ready (e.g. no live view frame available yet). */
    const val CANON_NOT_READY = 0xA102

    /** Canon: release failed, usually because the camera could not focus. */
    const val CANON_RELEASE_FAILED = 0xA009
}

object PtpContainerType {
    const val COMMAND = 1
    const val DATA = 2
    const val RESPONSE = 3
    const val EVENT = 4
}

/** Canon EOS event record types returned by EOS_GetEvent. */
object EosEventType {
    const val OBJECT_ADDED_EX = 0xC181
    const val REQUEST_OBJECT_TRANSFER = 0xC186
    const val PROP_VALUE_CHANGED = 0xC189
    const val AVAIL_LIST_CHANGED = 0xC18A
    const val CAMERA_STATUS_CHANGED = 0xC18B
    const val STORAGE_INFO_CHANGED = 0xC185
    const val AF_RESULT = 0xC1A3
    const val OBJECT_ADDED_EX64 = 0xC1A7

    /** Newer bodies (e.g. EOS 800D / T7i) announce a capture to RAM with this event. */
    const val REQUEST_OBJECT_TRANSFER64 = 0xC1A9
}

/** Canon EOS device properties. */
object EosProp {
    const val BATTERY_POWER = 0xD111
    const val CAPTURE_DESTINATION = 0xD11C
    const val EVF_OUTPUT_DEVICE = 0xD1B0
    const val EVF_MODE = 0xD1B3
    const val FOCUS_INFO_EX = 0xD1D3

    const val CAPTURE_DESTINATION_CARD = 2
    const val CAPTURE_DESTINATION_HOST = 4

    /** Card + host (bit combination of the two above). Not in libgphoto2; verified in phase 0. */
    const val CAPTURE_DESTINATION_CARD_AND_HOST = 6
    const val EVF_OUTPUT_NONE = 0
    const val EVF_OUTPUT_TFT = 1
    const val EVF_OUTPUT_PC = 2
}

const val CANON_USB_VENDOR_ID = 0x04A9

/** PTP object format code of EXIF/JPEG images. */
const val PTP_FORMAT_JPEG = 0x3801

fun hex16(value: Int): String = "0x%04X".format(value and 0xFFFF)
