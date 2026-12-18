package org.koitharu.kotatsu.core.prefs

import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppSettingsReadingModeTest {

	private val context = InstrumentationRegistry.getInstrumentation().targetContext
	private val prefs = PreferenceManager.getDefaultSharedPreferences(context)

	@After
	fun clearReadingPreferences() {
		prefs.edit {
			remove(AppSettings.KEY_SPEECH_BUBBLE_ZOOM)
			remove(AppSettings.KEY_PANEL_STEPPING)
			remove(AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING)
		}
	}

	@Test
	fun missingReadingPreferencesUseDefaults() {
		clearReadingPreferences()

		val settings = AppSettings(context)

		assertTrue(settings.isSpeechBubbleZoomEnabled)
		assertFalse(settings.isPanelSteppingEnabled)
		assertFalse(settings.isSequentialBubbleSteppingEnabled)
		assertEquals(
			3,
			setOf(
				AppSettings.KEY_SPEECH_BUBBLE_ZOOM,
				AppSettings.KEY_PANEL_STEPPING,
				AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING,
			).size,
		)
	}

	@Test
	fun startupAndRestoreNormalizeMutuallyExclusiveReadingModes() {
		prefs.edit {
			putBoolean(AppSettings.KEY_PANEL_STEPPING, true)
			putBoolean(AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING, true)
		}

		val settings = AppSettings(context)

		assertTrue(settings.isPanelSteppingEnabled)
		assertFalse(settings.isSequentialBubbleSteppingEnabled)
		assertFalse(prefs.getBoolean(AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING, true))

		prefs.edit {
			putBoolean(AppSettings.KEY_PANEL_STEPPING, true)
			putBoolean(AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING, true)
		}
		settings.upsertAll(emptyMap())

		assertTrue(settings.isPanelSteppingEnabled)
		assertFalse(settings.isSequentialBubbleSteppingEnabled)

		settings.upsertAll(
			mapOf(
				AppSettings.KEY_PANEL_STEPPING to true,
				AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING to true,
				AppSettings.KEY_SPEECH_BUBBLE_ZOOM to false,
			),
		)

		assertTrue(settings.isPanelSteppingEnabled)
		assertFalse(settings.isSequentialBubbleSteppingEnabled)
		assertTrue(prefs.all[AppSettings.KEY_PANEL_STEPPING] is Boolean)
		assertTrue(prefs.all[AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING] is Boolean)
		assertTrue(prefs.all[AppSettings.KEY_SPEECH_BUBBLE_ZOOM] is Boolean)

		settings.upsertAll(
			mapOf(
				AppSettings.KEY_PANEL_STEPPING to false,
				AppSettings.KEY_SEQUENTIAL_BUBBLE_STEPPING to true,
			),
		)

		assertFalse(settings.isPanelSteppingEnabled)
		assertTrue(settings.isSequentialBubbleSteppingEnabled)
	}
}
