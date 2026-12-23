package com.lagradost.cloudstream3.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.lagradost.cloudstream3.BuildConfig
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream4.rememberAppSettings
import com.mihon.presentation.settings.Preference
import com.mihon.presentation.settings.SearchableSettings
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf

/** Everything Rootfox TV adds on top of CloudStream, in one place */
object SettingsRootfoxScreen : SearchableSettings {
    @Composable
    override fun getTitleRes(): String = stringResource(R.string.app_name)

    @Composable
    override fun getPreferences(): List<Preference> {
        val settings = rememberAppSettings()

        return persistentListOf(
            Preference.PreferenceGroup(
                title = stringResource(R.string.title_downloads),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.ListPreference(
                        title = stringResource(R.string.fox_download_handler),
                        icon = painterResource(R.drawable.netflix_download),
                        preference = settings.general.downloadHandler,
                        entries = persistentMapOf(
                            0 to stringResource(R.string.fox_download_built_in),
                            1 to stringResource(R.string.fox_download_with_1dm),
                            2 to stringResource(R.string.fox_download_ask),
                        ),
                    ),
                    Preference.PreferenceItem.SliderPreference(
                        icon = painterResource(R.drawable.arrow_and_edge_24px),
                        preference = settings.general.concurrentConnections,
                        valueRange = 1..16,
                        title = stringResource(R.string.fox_turbo),
                        subtitle = stringResource(R.string.fox_turbo_des),
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.fox_wifi_only),
                        subtitle = stringResource(R.string.fox_wifi_only_des),
                        icon = painterResource(R.drawable.wifi_proxy_24px),
                        preference = settings.general.downloadWifiOnly
                    ),
                )
            ),
            Preference.PreferenceGroup(
                title = stringResource(R.string.fox_shield),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.automatic_plugin_updates),
                        subtitle = stringResource(R.string.fox_plugin_updates_des),
                        icon = painterResource(R.drawable.extension_24px),
                        preference = settings.plugins.autoUpdate,
                    ),
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.live_http_setting),
                        subtitle = stringResource(R.string.live_http_setting_des),
                        icon = painterResource(R.drawable.fox_live_tv),
                        preference = settings.live.plainHttp,
                    ),
                    Preference.PreferenceItem.InfoPreference(
                        title = stringResource(R.string.fox_shield_info)
                    ),
                )
            ),
            Preference.PreferenceGroup(
                title = stringResource(R.string.fox_about),
                preferenceItems = persistentListOf(
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.fox_welcome_setting),
                        subtitle = stringResource(R.string.fox_welcome_setting_des),
                        icon = painterResource(R.drawable.notifications_active_24px),
                        preference = settings.general.welcomeEnabled,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.app_name) + " " + BuildConfig.VERSION_NAME,
                        subtitle = "https://github.com/rootfoxdev/rootfox-tv",
                        icon = painterResource(R.drawable.ic_cloudstream_monochrome_big),
                        onClick = {
                            CloudStreamApp.openBrowser("https://github.com/rootfoxdev/rootfox-tv")
                        }
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.fox_credit, BuildConfig.UPSTREAM_VERSION),
                        subtitle = "https://github.com/recloudstream/cloudstream",
                        icon = painterResource(R.drawable.ic_github_logo),
                        onClick = {
                            CloudStreamApp.openBrowser("https://github.com/recloudstream/cloudstream")
                        }
                    ),
                )
            ),
        )
    }
}
