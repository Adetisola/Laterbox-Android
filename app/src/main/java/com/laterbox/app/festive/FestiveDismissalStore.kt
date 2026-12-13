package com.laterbox.app.festive

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.festiveStateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "laterbox_festive_state"
)

data class FestiveDismissalSnapshot(
    val dismissedChristmasYears: Set<Int> = emptySet(),
    val dismissedNewYearYears: Set<Int> = emptySet(),
)

/**
 * Local persistence for once-per-event-year dismissal of Christmas Day modal
 * and New Year midnight celebration. Isolated from debug simulation overrides.
 */
class FestiveDismissalStore(context: Context) {
    private val dataStore = context.applicationContext.festiveStateDataStore

    val snapshot: Flow<FestiveDismissalSnapshot> = dataStore.data
        .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
        .map { prefs ->
            FestiveDismissalSnapshot(
                dismissedChristmasYears = prefs[KEY_DISMISSED_CHRISTMAS_YEARS]
                    .orEmpty()
                    .mapNotNull { it.toIntOrNull() }
                    .toSet(),
                dismissedNewYearYears = prefs[KEY_DISMISSED_NEW_YEAR_YEARS]
                    .orEmpty()
                    .mapNotNull { it.toIntOrNull() }
                    .toSet(),
            )
        }

    suspend fun markChristmasModalDismissed(eventYear: Int) {
        runCatching {
            dataStore.edit { prefs ->
                val current = prefs[KEY_DISMISSED_CHRISTMAS_YEARS].orEmpty()
                prefs[KEY_DISMISSED_CHRISTMAS_YEARS] = current + eventYear.toString()
            }
        }
    }

    suspend fun markNewYearCelebrationDismissed(eventYear: Int) {
        runCatching {
            dataStore.edit { prefs ->
                val current = prefs[KEY_DISMISSED_NEW_YEAR_YEARS].orEmpty()
                prefs[KEY_DISMISSED_NEW_YEAR_YEARS] = current + eventYear.toString()
            }
        }
    }

    companion object {
        private val KEY_DISMISSED_CHRISTMAS_YEARS = stringSetPreferencesKey("dismissed_christmas_years")
        private val KEY_DISMISSED_NEW_YEAR_YEARS = stringSetPreferencesKey("dismissed_new_year_years")
    }
}
