package app.openradio

import android.content.res.Configuration

/**
 * Tells a language change apart from rotations, dark mode and other configuration changes, so
 * translated system surfaces are only rebuilt when their text can actually differ.
 */
internal class LocaleChangeDetector(initial: Configuration) {
    private var tags = initial.locales.toLanguageTags()

    /** True once per change of the language list; remembers [newConfig] for the next call. */
    fun hasChanged(newConfig: Configuration): Boolean {
        val newTags = newConfig.locales.toLanguageTags()
        if (newTags == tags) return false
        tags = newTags
        return true
    }
}
