package io.github.oescal.sony.protocol

import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

fun main(args: Array<String>) {
    val source = File(args[0])
    require(source.length() in 1..FirmwareCatalogue.MAX_BYTES.toLong())
    val today = LocalDate.now(ZoneOffset.UTC)
    val entries = FirmwareCatalogue.fromSony(source.readText(), today)
    val text = FirmwareCatalogue.encode(entries, today)
    check(FirmwareCatalogue.decode(text, today) == entries)
    File(args[1]).writeText(text)
}
