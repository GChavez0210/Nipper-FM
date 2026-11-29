package app.openradio.playback

import android.content.Context
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/**
 * Points Google Cast at the Nipper FM Styled Media Receiver so Cast devices show "Nipper FM".
 *
 * Options mirror Media3's `DefaultCastOptionsProvider`; only the receiver app ID differs.
 * Referenced by name from `src/play/AndroidManifest.xml` and kept in `proguard-rules.pro`.
 */
class NipperCastOptionsProvider : OptionsProvider {

    override fun getCastOptions(context: Context): CastOptions =
        CastOptions.Builder()
            .setReceiverApplicationId(RECEIVER_APP_ID)
            .setResumeSavedSession(false)
            .setEnableReconnectionService(false)
            .setStopReceiverApplicationWhenEndingSession(true)
            .setRemoteToLocalEnabled(true)
            .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null

    companion object {
        /** Nipper FM Styled Media Receiver registered in the Google Cast SDK Developer Console. */
        const val RECEIVER_APP_ID = "CB100D05"
    }
}
