package com.example.gps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

object BatteryOptimizationHelper {
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            runCatching {
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            }
        }
    }

    fun detectedManufacturerHint(): String {
        val m = Build.MANUFACTURER.lowercase()
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ->
                "Xiaomi / HyperOS: in Info app → Risparmio energetico imposta «Nessuna restrizione» e blocca Cairn nei Recenti."
            m.contains("huawei") || m.contains("honor") ->
                "Huawei / Honor: in Avvio app disattiva «Gestisci automaticamente» e lascia attivi Avvio automatico ed Esecuzione in background."
            m.contains("samsung") ->
                "Samsung One UI: in Info app → Batteria scegli «Senza restrizioni» per evitare pause con schermo spento."
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") ->
                "OPPO / OnePlus / Realme: abilita «Consenti attività in background» e blocca la scheda nei Recenti."
            else ->
                "Imposta la batteria di Sentiero su «Senza restrizioni» e disattiva la sospensione automatica delle app inutilizzate."
        }
    }
}
