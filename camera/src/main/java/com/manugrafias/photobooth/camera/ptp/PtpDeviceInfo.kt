package com.manugrafias.photobooth.camera.ptp

/** Subset of the PTP DeviceInfo dataset (ISO 15740 section 5.5.1). */
data class PtpDeviceInfo(
    val vendorExtensionId: Long,
    val vendorExtensionDesc: String,
    val operationsSupported: Set<Int>,
    val eventsSupported: Set<Int>,
    val propertiesSupported: Set<Int>,
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
    val serialNumber: String,
) {
    companion object {
        fun parse(data: ByteArray): PtpDeviceInfo {
            val r = PtpReader(data)
            r.u16() // standard version
            val vendorExtensionId = r.u32()
            r.u16() // vendor extension version
            val vendorExtensionDesc = r.string()
            r.u16() // functional mode
            val operations = r.u16Array().toSet()
            val events = r.u16Array().toSet()
            val properties = r.u16Array().toSet()
            r.u16Array() // capture formats
            r.u16Array() // image formats
            return PtpDeviceInfo(
                vendorExtensionId = vendorExtensionId,
                vendorExtensionDesc = vendorExtensionDesc,
                operationsSupported = operations,
                eventsSupported = events,
                propertiesSupported = properties,
                manufacturer = r.string(),
                model = r.string(),
                deviceVersion = r.string(),
                serialNumber = r.string(),
            )
        }
    }
}
