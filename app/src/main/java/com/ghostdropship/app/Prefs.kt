package com.ghostdropship.app

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("ghost_prefs", Context.MODE_PRIVATE)

    fun provider(c: Context): Provider = Provider.from(sp(c).getString("provider", null))
    fun setProvider(c: Context, p: Provider) = sp(c).edit().putString("provider", p.name).apply()

    fun apiKey(c: Context, p: Provider): String = sp(c).getString("key_${p.name}", "").orEmpty()
    fun setApiKey(c: Context, p: Provider, key: String) =
        sp(c).edit().putString("key_${p.name}", key.trim()).apply()

    fun model(c: Context, p: Provider): String {
        val saved = sp(c).getString("model_${p.name}", null)
        return if (saved != null && saved in p.models) saved else p.defaultModel
    }
    fun setModel(c: Context, p: Provider, model: String) =
        sp(c).edit().putString("model_${p.name}", model).apply()
}
