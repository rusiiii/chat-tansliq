package az.audit.manager

import android.content.Context
import android.net.Uri
import android.util.Xml
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import org.xmlpull.v1.XmlPullParser

/** XLSX və CSV fayllarından Instagram istifadəçi adlarını oxuyur (əlavə kitabxana lazım deyil). */
object FileParser {
    private val valid = Regex("^[a-z0-9._]{1,30}$")
    private val headers = setOf(
        "username", "user", "users", "istifadəçi", "istifadeci", "istifadəçi adı",
        "instagram", "profil", "ad", "name", "login"
    )

    fun normalize(raw: String): String? {
        var s = raw.trim().lowercase(Locale.ROOT)
        if (s.isEmpty()) return null
        if (s.contains("instagram.com/")) {
            s = s.substringAfter("instagram.com/").substringBefore("?").substringBefore("/").trim()
        }
        s = s.removePrefix("@")
        if (s in headers) return null
        return if (valid.matches(s)) s else null
    }

    fun parse(ctx: Context, uri: Uri): List<String> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalStateException("Fayl açılmadı")
        val cells: List<String> =
            if (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                parseXlsx(bytes)
            } else {
                var text = String(bytes, Charsets.UTF_8)
                if (text.startsWith("﻿")) text = text.substring(1)
                text.split(Regex("[\\n\\r,;\\t]+"))
            }
        return cells.mapNotNull { normalize(it) }
    }

    private fun parseXlsx(bytes: ByteArray): List<String> {
        var shared: List<String> = emptyList()
        val sheets = ArrayList<ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val n = e.name
                if (n == "xl/sharedStrings.xml") {
                    shared = parseShared(zip.readBytes())
                } else if (n.startsWith("xl/worksheets/") && n.endsWith(".xml")) {
                    sheets.add(zip.readBytes())
                }
            }
        }
        val out = ArrayList<String>()
        for (s in sheets) out.addAll(parseSheet(s, shared))
        return out
    }

    private fun parseShared(data: ByteArray): List<String> {
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(data), null)
        val list = ArrayList<String>()
        var sb = StringBuilder()
        var inSi = false
        var skip = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "si" -> { sb = StringBuilder(); inSi = true }
                    "rPh" -> skip = true
                    "t" -> {
                        val t = p.nextText()
                        if (inSi && !skip) sb.append(t)
                    }
                }
            } else if (ev == XmlPullParser.END_TAG) {
                when (p.name) {
                    "si" -> { list.add(sb.toString()); inSi = false }
                    "rPh" -> skip = false
                }
            }
            ev = p.next()
        }
        return list
    }

    private fun parseSheet(data: ByteArray, shared: List<String>): List<String> {
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(data), null)
        val out = ArrayList<String>()
        var cellType: String? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name) {
                    "c" -> cellType = p.getAttributeValue(null, "t")
                    "v" -> {
                        val v = p.nextText()
                        if (cellType == "s") {
                            shared.getOrNull(v.trim().toIntOrNull() ?: -1)?.let { out.add(it) }
                        } else {
                            out.add(v)
                        }
                    }
                    "t" -> {
                        if (cellType == "inlineStr") out.add(p.nextText())
                    }
                }
            }
            ev = p.next()
        }
        return out
    }
}
