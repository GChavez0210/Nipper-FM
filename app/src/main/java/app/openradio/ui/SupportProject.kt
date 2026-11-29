package app.openradio.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import app.openradio.R

private val supportPage = "https://buymeacoffee.com/gchavez0210".toUri()

internal fun openSupportPage(
    context: Context,
    provider: String? = CustomTabsClient.getPackageName(context, null),
) {
    if (provider != null) {
        try {
            val tab = CustomTabsIntent.Builder().build()
            tab.intent.setPackage(provider)
            tab.launchUrl(context, supportPage)
            return
        } catch (_: ActivityNotFoundException) {
            // The provider may have been removed or disabled since discovery.
        } catch (_: SecurityException) {
            // Try the unrestricted browser intent if the provider rejects the launch.
        }
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, supportPage))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.support_browser_unavailable, Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(context, R.string.support_browser_unavailable, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun SupportPrompt(
    saving: Boolean,
    onSupport: () -> Unit,
    onLater: () -> Unit,
    onDisable: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!saving) onLater() },
        title = { Text(stringResource(R.string.support_prompt_title)) },
        text = { Text(stringResource(R.string.support_prompt_body)) },
        confirmButton = {
            Column(Modifier.fillMaxWidth()) {
                Button(onClick = onSupport, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.support_project))
                }
                TextButton(onClick = onLater, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.support_maybe_later))
                }
                TextButton(onClick = onDisable, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.support_dont_ask_again))
                }
            }
        },
    )
}
