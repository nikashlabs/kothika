package com.nikashlabs.kothika.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timestampFormat = DateTimeFormatter.ofPattern("d MMM yyyy · h:mm a")
private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy")

fun formatTimestamp(epochMs: Long): String =
    timestampFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

/** e.g. "November 2026" — the list's section header. */
fun formatMonth(epochMs: Long): String =
    monthFormat.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

fun formatDuration(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
