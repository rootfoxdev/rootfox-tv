package com.lagradost.cloudstream3.ui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import com.lagradost.cloudstream3.BuildConfig
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream4.compose.WhiteButton
import com.lagradost.cloudstream4.compose.focusOutline
import com.lagradost.cloudstream4.rememberAppSettings
import kotlinx.coroutines.delay

/** Who made this and what changed. Shown once per version, and can be turned off for good.
 * @return true while it is on screen */
@Composable
fun WelcomeDialog(): Boolean {
    val settings = rememberAppSettings()
    var visible by rememberSaveable {
        mutableStateOf(
            settings.general.welcomeEnabled.get() &&
                    settings.general.welcomeSeenVersion.get() != BuildConfig.VERSION_NAME
        )
    }
    if (!visible) return false

    var neverAgain by rememberSaveable { mutableStateOf(false) }
    val closeButton = remember { FocusRequester() }

    fun close() {
        settings.general.welcomeSeenVersion.set(BuildConfig.VERSION_NAME)
        if (neverAgain) settings.general.welcomeEnabled.set(false)
        visible = false
    }

    // A TV remote starts on the close button
    LaunchedEffect(Unit) {
        delay(300) // The dialog window has to get focus first
        runCatching { closeButton.requestFocus() }
    }

    AlertDialog(
        modifier = Modifier.widthIn(max = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 760.dp else 460.dp).padding(horizontal = 20.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        containerColor = MaterialTheme.colorScheme.background,
        onDismissRequest = ::close,
        text = {
            if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Header()
                        WhatsNew()
                    }
                    Spacer(Modifier.width(24.dp))
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Contacts()
                        NeverAgain(neverAgain) { neverAgain = it }
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Header()
                    Contacts()
                    WhatsNew()
                    NeverAgain(neverAgain) { neverAgain = it }
                }
            }
        },
        confirmButton = {
            WhiteButton(
                text = stringResource(R.string.fox_close),
                onClick = ::close,
                modifier = Modifier.focusRequester(closeButton)
            )
        }
    )
    return true
}

@Composable
private fun Header() {
    Image(
        painter = painterResource(R.drawable.ic_launcher_foreground),
        contentDescription = null,
        modifier = Modifier.size(130.dp)
    )
    Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground
    )
    Text(
        text = stringResource(R.string.fox_welcome_tagline),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = stringResource(R.string.fox_welcome_built_by),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onBackground
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Contacts() {
    val context = LocalContext.current
    ContactRow(R.drawable.ic_baseline_public_24, "rootfox.dev") {
        context.open("https://rootfox.dev")
    }
    ContactRow(R.drawable.ic_github_logo, "github.com/rootfoxdev") {
        context.open("https://github.com/rootfoxdev")
    }
    ContactRow(R.drawable.fox_instagram, "@iamlovepreetsandhu2") {
        context.open("https://www.instagram.com/iamlovepreetsandhu2")
    }
    ContactRow(R.drawable.fox_mail, "lovepreet@rootfox.dev") {
        context.open("mailto:lovepreet@rootfox.dev")
    }
}

@Composable
private fun WhatsNew() {
    Text(
        text = stringResource(R.string.fox_whats_new, BuildConfig.VERSION_NAME),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
    Text(
        text = stringResource(R.string.fox_whats_new_text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
    )
}

@Composable
private fun NeverAgain(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .focusOutline()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.padding(12.dp)
        )
        Text(
            text = stringResource(R.string.fox_welcome_never),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

private fun Context.open(address: String) {
    val action = if (address.startsWith("mailto:")) Intent.ACTION_SENDTO else Intent.ACTION_VIEW
    try {
        startActivity(Intent(action, address.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Throwable) {
        // Most TVs have no browser or mail app
        showToast(R.string.app_not_found_error)
    }
}

@Composable
private fun ContactRow(icon: Int, text: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .focusOutline()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        androidx.compose.material3.Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}
