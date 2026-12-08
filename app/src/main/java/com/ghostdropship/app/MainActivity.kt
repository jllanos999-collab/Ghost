package com.ghostdropship.app

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider

class MainActivity : Activity() {

    private lateinit var rgProvider: RadioGroup
    private lateinit var etKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var tvOverlay: TextView
    private lateinit var tvAccessibility: TextView
    private lateinit var tvCount: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var storage: ProductStorage

    private val rbIds = mapOf(Provider.GEMINI to View.generateViewId(), Provider.CLAUDE to View.generateViewId())
    private var currentProvider = Provider.GEMINI

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        storage = ProductStorage(this)
        currentProvider = Prefs.provider(this)
        setContentView(buildUi())
        loadProviderIntoUi(currentProvider)

        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshProducts()
    }

    override fun onPause() {
        saveSettings(silent = true)
        super.onPause()
    }

    // ---------- UI ----------

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { setColor(Color.parseColor("#1E232B")); cornerRadius = dp(12).toFloat() }
        setPadding(dp(14), dp(12), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }

    private fun title(t: String) = TextView(this).apply {
        text = t; textSize = 16f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
    }

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }

    private fun statusRow(label: String, tv: TextView, action: Button): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = label; setTextColor(Color.LTGRAY) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(tv)
            addView(action)
        }

    private fun buildUi(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(32))
        }
        col.addView(TextView(this).apply {
            text = "👻 GhostDropship"; textSize = 26f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "Agente autónomo de dropshipping"; setTextColor(Color.GRAY)
        })

        // --- IA ---
        val ai = card()
        ai.addView(title("Cerebro IA"))
        rgProvider = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        Provider.entries.forEach { p ->
            rgProvider.addView(RadioButton(this).apply {
                id = rbIds.getValue(p); text = p.label; setTextColor(Color.WHITE)
            })
        }
        ai.addView(rgProvider)
        spModel = Spinner(this)
        ai.addView(spModel)
        etKey = EditText(this).apply {
            hint = "API Key"
            setHintTextColor(Color.GRAY); setTextColor(Color.WHITE)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        ai.addView(etKey)
        ai.addView(btn("Guardar") { saveSettings(silent = false) })
        col.addView(ai)

        rgProvider.setOnCheckedChangeListener { _, checkedId ->
            val p = rbIds.entries.firstOrNull { it.value == checkedId }?.key ?: return@setOnCheckedChangeListener
            if (p != currentProvider) {
                saveSettings(silent = true)       // guarda lo del proveedor anterior
                currentProvider = p
                Prefs.setProvider(this, p)
                loadProviderIntoUi(p)
            }
        }

        // --- Permisos ---
        val perms = card()
        perms.addView(title("Permisos"))
        tvOverlay = TextView(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        tvAccessibility = TextView(this).apply { setPadding(dp(8), 0, dp(8), 0) }
        perms.addView(statusRow("Superposición", tvOverlay, btn("Otorgar") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }))
        perms.addView(statusRow("Accesibilidad", tvAccessibility, btn("Activar") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Busca GhostDropship y actívalo. Si Android lo bloquea: Ajustes > Apps > GhostDropship > ⋮ > Permitir ajustes restringidos.")
        }))
        perms.addView(btn("Mostrar panel flotante") { launchOverlay() })
        col.addView(perms)

        // --- Productos ---
        val prod = card()
        prod.addView(title("Productos guardados"))
        tvCount = TextView(this).apply { setTextColor(Color.GRAY) }
        prod.addView(tvCount)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Actualizar") { refreshProducts() }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(btn("Abrir") { openCsv() }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(btn("Compartir") { shareCsv() }, LinearLayout.LayoutParams(0, -2, 1f))
        prod.addView(row)
        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        prod.addView(listContainer)
        col.addView(prod)

        return ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            addView(col)
        }
    }

    private fun loadProviderIntoUi(p: Provider) {
        rgProvider.check(rbIds.getValue(p))
        etKey.setText(Prefs.apiKey(this, p))
        spModel.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, p.models)
        spModel.setSelection(p.models.indexOf(Prefs.model(this, p)).coerceAtLeast(0))
        spModel.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                Prefs.setModel(this@MainActivity, currentProvider, currentProvider.models[pos])
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun saveSettings(silent: Boolean) {
        if (!::etKey.isInitialized) return
        Prefs.setApiKey(this, currentProvider, etKey.text.toString())
        val pos = spModel.selectedItemPosition
        if (pos in currentProvider.models.indices) Prefs.setModel(this, currentProvider, currentProvider.models[pos])
        Prefs.setProvider(this, currentProvider)
        if (!silent) toast("Guardado")
    }

    // ---------- Estado de permisos ----------

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val me = ComponentName(this, GhostAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun setIndicator(tv: TextView, active: Boolean) {
        tv.text = if (active) "● Activo" else "● Inactivo"
        tv.setTextColor(Color.parseColor(if (active) "#4CAF50" else "#F44336"))
    }

    private fun refreshStatus() {
        setIndicator(tvOverlay, Settings.canDrawOverlays(this))
        setIndicator(tvAccessibility, isAccessibilityEnabled())
    }

    private fun launchOverlay() {
        saveSettings(silent = true)
        if (!Settings.canDrawOverlays(this)) { toast("Primero otorga el permiso de Superposición"); return }
        if (!isAccessibilityEnabled()) toast("Aviso: el Servicio de Accesibilidad sigue inactivo")
        try {
            startForegroundService(Intent(this, OverlayService::class.java))
            toast("Panel flotante iniciado. Sal de la app para usarlo.")
        } catch (e: Exception) {
            toast("No se pudo iniciar el panel: ${e.message}")
        }
    }

    // ---------- Productos ----------

    private fun refreshProducts() {
        if (!::listContainer.isInitialized) return
        val list = storage.loadAll().asReversed()
        tvCount.text = "${list.size} producto(s) · Documents/GhostDropship/${ProductStorage.CSV_NAME}"
        listContainer.removeAllViews()
        if (list.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "Aún no hay productos. Usa el modo Cazador Viral."; setTextColor(Color.GRAY)
                setPadding(0, dp(8), 0, 0)
            })
            return
        }
        list.take(100).forEach { p ->
            listContainer.addView(TextView(this).apply {
                text = "${p.name}\n${p.price} · ${p.date}\n${p.url}" + if (p.notes.isNotBlank()) "\n${p.notes}" else ""
                setTextColor(Color.WHITE); textSize = 12f
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = GradientDrawable().apply { setColor(Color.parseColor("#2A3140")); cornerRadius = dp(8).toFloat() }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            })
        }
    }

    private fun csvUri(): Uri? {
        val f = storage.csvFile()
        if (!f.exists()) { toast("Todavía no existe el archivo CSV"); return null }
        return FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
    }

    private fun openCsv() {
        val uri = csvUri() ?: return
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "text/csv").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Abrir con"))
        } catch (e: ActivityNotFoundException) {
            toast("No hay ninguna app para abrir CSV. Usa Compartir.")
        }
    }

    private fun shareCsv() {
        val uri = csvUri() ?: return
        val i = Intent(Intent.ACTION_SEND).setType("text/csv")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(i, "Compartir productos"))
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
