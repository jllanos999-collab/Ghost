package com.ghostdropship.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Product(
    val date: String = "",
    val name: String = "",
    val url: String = "",
    val price: String = "",
    val notes: String = ""
)

/**
 * Copia maestra en el almacenamiento de la app (siempre fiable) y exportación
 * a la carpeta pública Documents/GhostDropship/ vía MediaStore (sin permisos de almacenamiento).
 */
class ProductStorage(context: Context) {

    private val ctx = context.applicationContext
    private val gson = GsonBuilder().setPrettyPrinting().create()

    companion object {
        const val CSV_NAME = "productos_ganadores.csv"
        const val JSON_NAME = "productos_ganadores.json"
        const val PUBLIC_DIR = "Documents/GhostDropship/"
        /** ";" abre bien en Excel con configuración regional en español; cámbialo a "," si usas Excel en inglés. */
        const val SEPARATOR = ";"
        private const val TAG = "ProductStorage"
        private val lock = Any()
    }

    private fun baseDir(): File {
        val d = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: ctx.filesDir, "GhostDropship")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun csvFile() = File(baseDir(), CSV_NAME)
    private fun jsonFile() = File(baseDir(), JSON_NAME)

    fun loadAll(): List<Product> = synchronized(lock) {
        val f = jsonFile()
        if (!f.exists()) return emptyList()
        try {
            val type = object : TypeToken<List<Product>>() {}.type
            (gson.fromJson<List<Product>>(f.readText(Charsets.UTF_8), type) ?: emptyList())
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo leer el JSON", e)
            emptyList()
        }
    }

    /** Guarda el producto. Devuelve true si también se exportó a la carpeta pública. */
    fun save(data: ProductData): Boolean = synchronized(lock) {
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
        val product = Product(
            date, data.name.ifBlank { "N/D" }, data.url.ifBlank { "N/D" },
            data.price.ifBlank { "N/D" }, data.notes
        )
        val list = loadAll().toMutableList()
        val duplicate = list.any {
            (product.url != "N/D" && it.url == product.url) ||
                (product.url == "N/D" && it.name.equals(product.name, ignoreCase = true))
        }
        if (!duplicate) list.add(product)

        val jsonText = gson.toJson(list, object : TypeToken<List<Product>>() {}.type)
        val csvText = buildCsv(list)
        jsonFile().writeText(jsonText, Charsets.UTF_8)
        csvFile().writeBytes(csvBytes(csvText))

        val okCsv = exportPublic(CSV_NAME, "text/csv", csvBytes(csvText))
        val okJson = exportPublic(JSON_NAME, "application/json", jsonText.toByteArray(Charsets.UTF_8))
        okCsv && okJson
    }

    private fun csvBytes(text: String): ByteArray =
        byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)

    private fun buildCsv(list: List<Product>): String {
        val sb = StringBuilder()
        sb.append(listOf("Fecha", "Nombre", "Enlace", "Precio proveedor", "Notas").joinToString(SEPARATOR)).append("\r\n")
        for (p in list) {
            sb.append(listOf(p.date, p.name, p.url, p.price, p.notes).joinToString(SEPARATOR) { esc(it) }).append("\r\n")
        }
        return sb.toString()
    }

    private fun esc(v: String): String {
        val clean = v.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(SEPARATOR) || clean.contains('"')) "\"" + clean.replace("\"", "\"\"") + "\"" else clean
    }

    private fun exportPublic(name: String, mime: String, bytes: ByteArray): Boolean {
        return try {
            val resolver = ctx.contentResolver
            val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

            var uri = resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(name, PUBLIC_DIR),
                null
            )?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(collection, c.getLong(0)) else null }

            var written = false
            if (uri != null) {
                written = try {
                    resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
                } catch (e: Exception) {
                    Log.w(TAG, "No se pudo sobrescribir $name (¿creado por otra instalación?)", e)
                    false
                }
            }
            if (!written) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, PUBLIC_DIR)
                }
                uri = resolver.insert(collection, values)
                written = uri != null && resolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
            }
            written
        } catch (e: Exception) {
            Log.e(TAG, "Error exportando $name a Documents", e)
            false
        }
    }
}
