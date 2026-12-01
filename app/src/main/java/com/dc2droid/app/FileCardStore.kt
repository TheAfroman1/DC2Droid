package com.dc2droid.app

import android.content.Context
import com.dc2droid.protocol.CardStore
import com.dc2droid.protocol.Protocol
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Memory cards as files in the app's own storage: cards/<name>.bin, plain
 * 128 KB VMU images (the same files PSP2DC keeps on the Memory Stick, so they
 * can be copied between the two). Backups go to cards/backup/.
 */
class FileCardStore(context: Context) : CardStore {
    private val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "cards").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("cards", Context.MODE_PRIVATE)

    private fun file(name: String): File {
        val match = dir.listFiles { f -> f.isFile && f.name.equals("$name.bin", ignoreCase = true) }?.firstOrNull()
        return match ?: File(dir, "$name.bin")
    }

    override fun read(name: String): ByteArray? {
        val f = file(name)
        if (!f.isFile || f.length() != Protocol.CARD_BYTES.toLong()) return null
        return runCatching { f.readBytes() }.getOrNull()
    }

    override fun write(name: String, data: ByteArray): Boolean = runCatching {
        val f = file(name)
        val tmp = File(dir, "${f.name}.tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(f)) { f.delete(); check(tmp.renameTo(f)) }
    }.isSuccess

    override fun exists(name: String) = file(name).isFile

    override fun backup(name: String) {
        val f = file(name)
        if (!f.isFile) return
        val b = File(dir, "backup").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        runCatching { f.copyTo(File(b, "$name-$stamp.bin"), overwrite = true) }
        // keep the last ten
        b.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
    }

    fun list(): List<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }?.map { it.name.removeSuffix(".bin") }?.sorted() ?: emptyList()

    override var current: String
        get() = prefs.getString("current", "card1") ?: "card1"
        set(v) { prefs.edit().putString("current", v).apply() }
    override var baseName: String
        get() = prefs.getString("baseName", "") ?: ""
        set(v) { prefs.edit().putString("baseName", v).apply() }
    override var baseCrc: Long
        get() = prefs.getLong("baseCrc", 0)
        set(v) { prefs.edit().putLong("baseCrc", v).apply() }
}
