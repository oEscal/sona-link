package io.github.oescal.sony.protocol

/** V2 Table 2 wire facts cross-checked against Nullpoint's peripheral codec/tests.
 * See THIRD_PARTY_NOTICES.md. Table 1 opcodes must never be used for these frames. */
class PeripheralCommands {
    var listType: Int = 2
    // SonyHeadphonesClient ProtocolV2T2, PeripheralStatusPairingDeviceManagementCommon.
    fun pairingStatus() = bytes(0x32, listType)
    fun pairingSet(enabled: Boolean) = bytes(0x34, listType, if (enabled) 1 else 0, 0)
    fun pairing(p: ByteArray): Boolean {
        require(p.size == 4 && p[0].u() in setOf(0x33, 0x35) && p[1].u() == listType && p[2].u() in 0..1)
        check(p[3].u() == 0) { "Pairing is unavailable on the headphones." }
        return p[2].u() == 1
    }
    fun get() = bytes(0x36, listType)
    private fun encodeAddress(value: String): ByteArray {
        require(Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}").matches(value)) { "Invalid Bluetooth address" }
        return value.uppercase().toByteArray(Charsets.US_ASCII)
    }
    fun connect(address: String, enabled: Boolean) = bytes(0x3c, listType, if (enabled) 1 else 0) + encodeAddress(address)
    fun playback(address: String) = bytes(0x3c, 1) + encodeAddress(address)
    fun decode(p: ByteArray): List<ConnectedHost> {
        require(p.size >= 4 && p[0].u() in listOf(0x37, 0x39) && p[1].u() in listOf(0, 2))
        require(p[2].u() <= 64) { "Too many connected devices" }
        var index = 3
        val hosts = List(p[2].u()) {
            val fixed = if (p[1].u() == 2) 22 else 19
            require(index + fixed < p.size) { "Truncated device list" }
            val address = p.copyOfRange(index, index + 17).toString(Charsets.US_ASCII)
            encodeAddress(address)
            index += 17
            val slot = p[index++].u()
            require(slot in 0..2)
            val deviceClass = if (p[1].u() == 2) {
                ((p[index++].u() shl 16) or (p[index++].u() shl 8) or p[index++].u())
            } else 0xffffff
            val length = p[index++].u()
            require(length <= 248) { "Device name is too long" }
            require(index + length < p.size) { "Truncated device name" }
            val name = p.copyOfRange(index, index + length).toString(Charsets.UTF_8).trimEnd('\u0000')
            index += length
            ConnectedHost(address.uppercase(), name.ifBlank { address }, slot, deviceClass)
        }
        require(index + 1 == p.size && p[index].u() in 0..2)
        require(hosts.map { it.address }.distinct().size == hosts.size)
        val playbackSlot = p[index].u()
        return hosts.map { it.copy(playback = it.slot > 0 && it.slot == playbackSlot) }
    }
    fun matchesResult(p: ByteArray, address: String, connected: Boolean?): Boolean {
        val offset = if (connected == null) 3 else 4
        return p.size == offset + 17 && p[0].u() == 0x3d &&
            p[1].u() == (if (connected == null) 1 else listType) &&
            (connected == null || p[2].u() == if (connected) 1 else 0) &&
            p.copyOfRange(offset, p.size).toString(Charsets.US_ASCII).equals(address, ignoreCase = true)
    }
    fun checkResult(p: ByteArray, connected: Boolean?) {
        if (connected == null) {
            check(p[2].u() == 0) {
                when (p[2].u()) {
                    2 -> "Cannot switch playback during a call."
                    3 -> "That device has no connected audio stream."
                    4 -> "A voice assistant is using the audio."
                    else -> "The headphones refused to switch playback."
                }
            }
        } else {
            val outcome = p[3].u() and 15
            check(outcome == 0 || outcome == 2) {
                if (outcome == 3) "The headphones are busy. Try again."
                else "The headphones refused to ${if (connected) "connect to" else "disconnect from"} that device."
            }
        }
    }
}
