package app.openradio

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayLocalizationResourcesTest {

    private fun contextFor(locale: Locale): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }

    @Test
    fun supporterPriceSubstitutionWorksInEnglishUsSpanishAndFallback() {
        val price = "$4.99"
        assertEquals(
            "One-time purchase · $4.99",
            contextFor(Locale.US).getString(R.string.supporter_price, price),
        )
        assertEquals(
            "Compra única · $4.99",
            contextFor(Locale.forLanguageTag("es-US")).getString(R.string.supporter_price, price),
        )
        assertEquals(
            "One-time purchase · $4.99",
            contextFor(Locale.FRANCE).getString(R.string.supporter_price, price),
        )
    }

    @Test
    fun supporterBrandNameAndCopyResolveProperly() {
        val esUs = contextFor(Locale.forLanguageTag("es-US"))
        assertEquals("Nipper Fan", esUs.getString(R.string.supporter_badge))
        assertEquals("Hazte Fan", esUs.getString(R.string.supporter_purchase))
        assertTrue(esUs.getString(R.string.supporter_description).contains("Nipper Fan"))
        assertEquals("Intentar de nuevo", esUs.getString(R.string.supporter_retry))

        val en = contextFor(Locale.US)
        assertEquals("Nipper Fan", en.getString(R.string.supporter_badge))
        assertEquals("Become a Fan", en.getString(R.string.supporter_purchase))
    }

    @Test
    fun playSupporterResourcesMatchKeysAndPlaceholders() {
        LocalizationResourcesTest.assertStringResourceParity(
            defaultFile = File("src/play/res/values/supporter_strings.xml"),
            localizedFile = File("src/play/res/values-es-rUS/supporter_strings.xml"),
        )
    }

    @Test
    fun supporterPendingFailureRetryStatesAndProductIdStayIntact() {
        val en = contextFor(Locale.US)
        val esUs = contextFor(Locale.forLanguageTag("es-US"))

        assertEquals("supporter", app.openradio.ui.settings.SUPPORTER_PRODUCT_ID)
        assertEquals("Your purchase is pending in Google Play.", en.getString(R.string.supporter_pending))
        assertEquals("Tu compra está pendiente en Google Play.", esUs.getString(R.string.supporter_pending))
        assertEquals("Confirming your purchase with Google Play…", en.getString(R.string.supporter_confirming))
        assertEquals("Confirmando tu compra con Google Play…", esUs.getString(R.string.supporter_confirming))
        assertEquals("Checking Google Play…", en.getString(R.string.supporter_loading))
        assertEquals("Consultando Google Play…", esUs.getString(R.string.supporter_loading))
        assertEquals("The badge is currently unavailable from Google Play.", en.getString(R.string.supporter_unavailable))
        assertEquals("La insignia no está disponible en este momento en Google Play.", esUs.getString(R.string.supporter_unavailable))

        val formattedPrice = "$4.99"
        val esPrice = esUs.getString(R.string.supporter_price, formattedPrice)
        assertEquals(1, esPrice.split(formattedPrice).size - 1)
    }
}
