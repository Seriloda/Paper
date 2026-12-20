package com.paper.core.storage

import com.paper.core.common.tr
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemePref { SYSTEM, LIGHT, DARK }
enum class ViewMode { LIST, GRID }
enum class SortBy { NAME, MODIFIED, SIZE, TYPE }

/** Auto-save interval for editors. OFF keeps only the crash-recovery draft. */
enum class AutoSave(val seconds: Int, val label: String) {
    OFF(0, tr("关闭（仅保留恢复草稿）")), S30(30, tr("每 30 秒")), M1(60, tr("每 1 分钟")), M5(300, tr("每 5 分钟"))
}

data class AppSettings(
    val theme: ThemePref = ThemePref.SYSTEM,
    val viewMode: ViewMode = ViewMode.LIST,
    val sortBy: SortBy = SortBy.NAME,
    val sortAscending: Boolean = true,
    val foldersFirst: Boolean = true,
    val showHidden: Boolean = false,
    val thumbnails: Boolean = true,
    val autoSave: AutoSave = AutoSave.M1,
    val pdfDarkMode: Boolean = false,
    val confirmDelete: Boolean = true,
    val onboardingDone: Boolean = false,
    /** Opaque bars, sheets and dialogs instead of glass (Apple: Reduce Transparency). */
    val reduceTransparency: Boolean = false,
    /** Stronger separators, rims and secondary labels (Apple: Increase Contrast). */
    val increaseContrast: Boolean = false,
    /** No grow/bounce/slide: springs settle at once (Apple: Reduce Motion). */
    val reduceMotion: Boolean = false,
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "paper_settings")

class SettingsRepository(private val context: Context) {
    private object K {
        val theme = stringPreferencesKey("theme")
        val view = stringPreferencesKey("view")
        val sort = stringPreferencesKey("sort")
        val asc = booleanPreferencesKey("asc")
        val foldersFirst = booleanPreferencesKey("folders_first")
        val hidden = booleanPreferencesKey("hidden")
        val thumbs = booleanPreferencesKey("thumbs")
        val autosave = stringPreferencesKey("autosave")
        val pdfDark = booleanPreferencesKey("pdf_dark")
        val confirmDelete = booleanPreferencesKey("confirm_delete")
        val onboarding = booleanPreferencesKey("onboarding")
        val schema = intPreferencesKey("schema")
        val reduceTransparency = booleanPreferencesKey("reduce_transparency")
        val increaseContrast = booleanPreferencesKey("increase_contrast")
        val reduceMotion = booleanPreferencesKey("reduce_motion")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            theme = p[K.theme]?.let { runCatching { ThemePref.valueOf(it) }.getOrNull() } ?: ThemePref.SYSTEM,
            viewMode = p[K.view]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: ViewMode.LIST,
            sortBy = p[K.sort]?.let { runCatching { SortBy.valueOf(it) }.getOrNull() } ?: SortBy.NAME,
            sortAscending = p[K.asc] ?: true,
            foldersFirst = p[K.foldersFirst] ?: true,
            showHidden = p[K.hidden] ?: false,
            thumbnails = p[K.thumbs] ?: true,
            autoSave = p[K.autosave]?.let { runCatching { AutoSave.valueOf(it) }.getOrNull() } ?: AutoSave.M1,
            pdfDarkMode = p[K.pdfDark] ?: false,
            confirmDelete = p[K.confirmDelete] ?: true,
            onboardingDone = p[K.onboarding] ?: false,
            reduceTransparency = p[K.reduceTransparency] ?: false,
            increaseContrast = p[K.increaseContrast] ?: false,
            reduceMotion = p[K.reduceMotion] ?: false,
        )
    }

    suspend fun setTheme(v: ThemePref) = context.dataStore.edit { it[K.theme] = v.name }
    suspend fun setViewMode(v: ViewMode) = context.dataStore.edit { it[K.view] = v.name }
    suspend fun setSort(by: SortBy, ascending: Boolean) = context.dataStore.edit { it[K.sort] = by.name; it[K.asc] = ascending }
    suspend fun setFoldersFirst(v: Boolean) = context.dataStore.edit { it[K.foldersFirst] = v }
    suspend fun setShowHidden(v: Boolean) = context.dataStore.edit { it[K.hidden] = v }
    suspend fun setThumbnails(v: Boolean) = context.dataStore.edit { it[K.thumbs] = v }
    suspend fun setAutoSave(v: AutoSave) = context.dataStore.edit { it[K.autosave] = v.name }
    suspend fun setPdfDarkMode(v: Boolean) = context.dataStore.edit { it[K.pdfDark] = v }
    suspend fun setConfirmDelete(v: Boolean) = context.dataStore.edit { it[K.confirmDelete] = v }
    suspend fun setReduceTransparency(v: Boolean) = context.dataStore.edit { it[K.reduceTransparency] = v }
    suspend fun setIncreaseContrast(v: Boolean) = context.dataStore.edit { it[K.increaseContrast] = v }
    suspend fun setReduceMotion(v: Boolean) = context.dataStore.edit { it[K.reduceMotion] = v }
    suspend fun setOnboardingDone(v: Boolean) = context.dataStore.edit { it[K.onboarding] = v; it[K.schema] = 1 }
}
