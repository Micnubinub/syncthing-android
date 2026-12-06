package com.micnubinub.syncthing.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.EntryProviderScope
import com.micnubinub.syncthing.R
import com.micnubinub.syncthing.navigation.LocalSyncthingService
import com.micnubinub.syncthing.service.Constants
import com.micnubinub.syncthing.service.SyncthingService
import kotlinx.coroutines.launch
import me.zhanghai.compose.preference.MultiSelectListPreference
import me.zhanghai.compose.preference.Preference
import me.zhanghai.compose.preference.SwitchPreference
import me.zhanghai.compose.preference.TextFieldPreference
import me.zhanghai.compose.preference.rememberPreferenceState

fun EntryProviderScope<SettingsRoute>.settingsTroubleshootingEntry() {
    entry<SettingsRoute.Troubleshooting> {
        SettingsTroubleshootingScreen()
    }
}

@Composable
fun SettingsTroubleshootingScreen() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val rootNavigator = com.micnubinub.syncthing.navigation.LocalRootNavigator.current
    val logRoute = com.micnubinub.syncthing.navigation.RootRoute.Log

    val issueTrackerUrl = stringResource(R.string.issue_tracker_url)

    val stTraceOptions by rememberPreferenceState(
        Constants.PREF_DEBUG_FACILITIES_AVAILABLE,
        getFallbackDebugFacilities()
    )
    val stTraceSelection =
        rememberPreferenceState(Constants.PREF_DEBUG_FACILITIES_ENABLED, setOf<String>())
    val envVars = rememberPreferenceState(Constants.PREF_ENVIRONMENT_VARIABLES, "")

    SettingsScaffold(
        title = stringResource(R.string.category_debug),
    ) {
        item {
            Preference(
                title = { Text(stringResource(R.string.report_issue_title)) },
                summary = {
                    Text(
                        stringResource(
                            R.string.open_issue_tracker_summary,
                            issueTrackerUrl
                        )
                    )
                },
                onClick = { uriHandler.openUri(issueTrackerUrl) }
            )
        }
        item {
            VerboseLogPreference()
        }
        item {
            Preference(
                title = { Text(stringResource(R.string.open_log)) },
                summary = { Text(stringResource(R.string.open_log_summary)) },
                onClick = {
                    rootNavigator.navigateTo(logRoute)
                }
            )
        }
        item {
            val selectedValues = stTraceSelection.value.intersect(stTraceOptions)
            MultiSelectListPreference(
                title = { Text(stringResource(R.string.sttrace_title)) },
                summary = {
                    Text(
                        text =
                            if (selectedValues.isNotEmpty())
                                stTraceSelection.value.joinToString()
                            else
                                stringResource(R.string.sttrace_none_selected)
                    )
                },
                value = selectedValues,
                onValueChange = { stTraceSelection.value = it },
                values = stTraceOptions.sorted(),
            )
        }
        item {
            TextFieldPreference(
                title = { Text(stringResource(R.string.environment_variables)) },
                state = envVars,
                textToValue = { validateEnvVars(it, context) }
            )
        }
        item {
            ResetDatabasePreference()
        }
        item {
            ResetDeltasPreference()
        }
    }
}

@Composable
private fun VerboseLogPreference() {
    val activity = LocalActivity.current
    val context = LocalContext.current
    val sharedPreferences = remember(context) {
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
    }
    val verboseLog = rememberPreferenceState(Constants.PREF_VERBOSE_LOG, false)

    var showAlert by rememberSaveable { mutableStateOf(false) }

    SwitchPreference(
        title = { Text(stringResource(R.string.verbose_log_title)) },
        summary = { Text(stringResource(R.string.verbose_log_summary)) },
        value = verboseLog.value,
        onValueChange = { showAlert = true }
    )
    if (showAlert) {
        AlertDialog(
            title = { Text(stringResource(R.string.dialog_settings_restart_app_title)) },
            text = { Text(stringResource(R.string.dialog_settings_restart_app_question)) },
            onDismissRequest = { showAlert = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val newValue = !verboseLog.value
                        // Commit synchronously so the value is persisted before restart.
                        sharedPreferences.edit()
                            .putBoolean(Constants.PREF_VERBOSE_LOG, newValue)
                            .commit()
                        verboseLog.value = newValue
                        showAlert = false
                        restartApp(activity)
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAlert = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

private fun restartApp(activity: Activity?) {
    if (activity == null || activity.isFinishing) {
        return
    }

    val context = activity.applicationContext
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
    val mainIntent = launchIntent?.component?.let { Intent.makeRestartActivityTask(it) } ?: return

    // Stop the service and relaunch the app. Avoid killing the process so service teardown
    // can complete normally.
    activity.stopService(Intent(activity, SyncthingService::class.java))
    activity.finishAndRemoveTask()
    context.startActivity(mainIntent)
}

@Composable
private fun ResetDatabasePreference() {
    val context = LocalContext.current
    val stService = LocalSyncthingService.current
    val scope = rememberCoroutineScope()

    var showAlert by rememberSaveable { mutableStateOf(false) }

    Preference(
        title = { Text(stringResource(R.string.st_reset_database_title)) },
        onClick = { showAlert = true }
    )
    if (showAlert) {
        AlertDialog(
            title = { Text(stringResource(R.string.st_reset_database_title)) },
            text = { Text(stringResource(R.string.st_reset_database_question)) },
            onDismissRequest = { showAlert = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAlert = false
                        scope.launch {
                            if (stService == null) {
                                Toast.makeText(
                                    context, R.string.st_reset_database_failed, Toast.LENGTH_LONG
                                ).show()
                                return@launch
                            }
                            val result =
                                stService.performMaintenanceAndAwait(
                                    SyncthingService.ACTION_RESET_DATABASE
                                )
                            Toast.makeText(
                                context,
                                if (result == SyncthingService.MaintenanceResult.COMPLETED) {
                                    R.string.st_reset_database_done
                                } else {
                                    R.string.st_reset_database_failed
                                },
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAlert = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

@Composable
private fun ResetDeltasPreference() {
    val context = LocalContext.current
    val stService = LocalSyncthingService.current
    val scope = rememberCoroutineScope()

    var showAlert by rememberSaveable { mutableStateOf(false) }

    Preference(
        title = { Text(stringResource(R.string.st_reset_deltas_title)) },
        onClick = { showAlert = true }
    )
    if (showAlert) {
        AlertDialog(
            title = { Text(stringResource(R.string.st_reset_deltas_title)) },
            text = { Text(stringResource(R.string.st_reset_deltas_question)) },
            onDismissRequest = { showAlert = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAlert = false
                        scope.launch {
                            if (stService == null) {
                                Toast.makeText(
                                    context, R.string.st_reset_deltas_failed, Toast.LENGTH_LONG
                                ).show()
                                return@launch
                            }
                            val result =
                                stService.performMaintenanceAndAwait(
                                    SyncthingService.ACTION_RESET_DELTAS
                                )
                            Toast.makeText(
                                context,
                                if (result == SyncthingService.MaintenanceResult.COMPLETED) {
                                    R.string.st_reset_deltas_done
                                } else {
                                    R.string.st_reset_deltas_failed
                                },
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAlert = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}

private fun validateEnvVars(input: String, context: Context): String? {
    if (input.isEmpty()) {
        return input
    }

    val isValid = input.split(" ").all { pair ->
        pair.split("=", limit = 2).size == 2
    }

    if (isValid) {
        return input
    }

    // Found an invalid "VAR=VALUE" pair.
    Toast.makeText(context, R.string.toast_invalid_environment_variables, Toast.LENGTH_LONG).show()
    return null
}

// Syncthing v0.14.47 debug facilities.
private fun getFallbackDebugFacilities(): Set<String> = setOf(
    "beacon",
    "config",
    "connections",
    "db",
    "dialer",
    "discover",
    "events",
    "fs",
    "http",
    "main",
    "model",
    "nat",
    "pmp",
    "protocol",
    "scanner",
    "sha256",
    "stats",
    "sync",
    "upgrade",
    "upnp",
    "versioner",
    "walkfs",
    "watchaggregator",
)
