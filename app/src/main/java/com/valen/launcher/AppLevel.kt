package com.valen.launcher

import android.content.ComponentName
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * How much friction an app gets, per package. Each level includes everything the previous ones do:
 * a pause before opening it (and, with the accessibility service on, no opening it from Android
 * Settings), then disappearing from search and favorites, then the ten-minute wait to reach it.
 */
enum class AppLevel(val value: String?, val label: String, val description: String) {
    Free(null, "Libre", "Se abre al instante."),
    Pause("pause", "Con pausa", "Cuenta regresiva antes de abrirla, que crece con cada apertura del día."),
    Hidden("hidden", "Oculta", "Con pausa, y no aparece en el buscador ni en favoritos. Se abre desde Ajustes › Aplicaciones ocultas."),
    Locked("locked", "Bloqueada", "Para abrirla o desbloquearla hay que esperar 10 minutos en Ajustes › Apps bloqueadas.");

    companion object {
        fun from(value: String?): AppLevel = entries.firstOrNull { it.value != null && it.value == value } ?: Free
    }
}

fun levelKey(packageName: String) = stringPreferencesKey("level:$packageName")

fun Preferences?.levelOf(packageName: String): AppLevel = AppLevel.from(this?.get(levelKey(packageName)))

fun MutablePreferences.setLevel(packageName: String, level: AppLevel) {
    if (level.value == null) remove(levelKey(packageName)) else this[levelKey(packageName)] = level.value
}

// ---- Settings saved before levels existed ------------------------------------------------------
//
// Before 1.2 each app had up to four independent switches: "hidden:<pkg>", "lock-foreground:<pkg>",
// "protect-foreground:<pkg>" (all per package) and "restricted:<component>" (per launcher activity),
// stored as "on"/"off". They become the strongest level they imply. This runs on the stored
// settings before anything reads them, and again on every imported backup, since older backups
// still use the old keys.

private val legacyPrefixes = listOf("hidden:", "lock-foreground:", "protect-foreground:", "restricted:")

private fun Preferences.hasLegacyLevels() = asMap().keys.any { key -> legacyPrefixes.any { key.name.startsWith(it) } }

fun MutablePreferences.convertLegacyLevels() {
    val levels = mutableMapOf<String, AppLevel>()
    fun raise(packageName: String, level: AppLevel) {
        if (level > (levels[packageName] ?: AppLevel.Free)) levels[packageName] = level
    }
    asMap().entries.toList().forEach { (key, value) ->
        val name = key.name
        val prefix = legacyPrefixes.firstOrNull { name.startsWith(it) } ?: return@forEach
        @Suppress("UNCHECKED_CAST")
        remove(key as Preferences.Key<Any>)
        if (value != "on") return@forEach
        val target = name.removePrefix(prefix)
        when (prefix) {
            "lock-foreground:" -> raise(target, AppLevel.Locked)
            "hidden:" -> raise(target, AppLevel.Hidden)
            "protect-foreground:" -> raise(target, AppLevel.Pause)
            "restricted:" -> ComponentName.unflattenFromString(target)?.let { raise(it.packageName, AppLevel.Pause) }
        }
    }
    levels.forEach { (packageName, level) ->
        if (level > levelOf(packageName)) setLevel(packageName, level)
    }
}

internal val legacyLevelsMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) = currentData.hasLegacyLevels()
    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply { convertLegacyLevels() }.toPreferences()
    override suspend fun cleanUp() {}
}
