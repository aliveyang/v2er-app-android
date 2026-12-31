package me.ghui.v2er.v3.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.core.ui.theme.parseScheduleTime
import java.time.LocalTime

private enum class TimePickerTarget {
    DAY_START,
    NIGHT_START,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DarkModeSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DarkModeSettingsViewModel = hiltViewModel(),
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    var pickerTarget by remember { mutableStateOf<TimePickerTarget?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            V2erTopBar(
                title = "深色模式",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            DarkModeOptionRow(
                title = "跟随系统",
                selected = config.mode == DarkModeMode.FOLLOW_SYSTEM,
                onClick = { viewModel.setMode(DarkModeMode.FOLLOW_SYSTEM) },
            )

            DarkModeOptionRow(
                title = "定时切换",
                selected = config.mode == DarkModeMode.SCHEDULED,
                onClick = { viewModel.setMode(DarkModeMode.SCHEDULED) },
            )

            DarkModeOptionRow(
                title = "始终浅色",
                selected = config.mode == DarkModeMode.ALWAYS_LIGHT,
                onClick = { viewModel.setMode(DarkModeMode.ALWAYS_LIGHT) },
            )

            DarkModeOptionRow(
                title = "始终深色",
                selected = config.mode == DarkModeMode.ALWAYS_DARK,
                onClick = { viewModel.setMode(DarkModeMode.ALWAYS_DARK) },
            )

            if (config.mode == DarkModeMode.SCHEDULED) {
                V2erDivider(modifier = Modifier.padding(top = 6.dp))

                Text(
                    text = "定时时间段",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 4.dp),
                )

                ListItem(
                    headlineContent = { Text("日间开始时间") },
                    trailingContent = {
                        Text(
                            text = config.dayStartTime,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    modifier = Modifier.clickable { pickerTarget = TimePickerTarget.DAY_START },
                )

                ListItem(
                    headlineContent = { Text("夜间开始时间") },
                    trailingContent = {
                        Text(
                            text = config.nightStartTime,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    },
                    modifier = Modifier.clickable { pickerTarget = TimePickerTarget.NIGHT_START },
                )
            }
        }
    }

    pickerTarget?.let { target ->
        val initialTime = when (target) {
            TimePickerTarget.DAY_START -> parseScheduleTime(config.dayStartTime, LocalTime.of(7, 0))
            TimePickerTarget.NIGHT_START -> parseScheduleTime(config.nightStartTime, LocalTime.of(19, 0))
        }
        val state = rememberTimePickerState(
            initialHour = initialTime.hour,
            initialMinute = initialTime.minute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { pickerTarget = null },
            title = {
                Text(
                    if (target == TimePickerTarget.DAY_START) "日间开始时间" else "夜间开始时间",
                )
            },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (target) {
                            TimePickerTarget.DAY_START -> viewModel.setDayStartTime(state.hour, state.minute)
                            TimePickerTarget.NIGHT_START -> viewModel.setNightStartTime(state.hour, state.minute)
                        }
                        pickerTarget = null
                    },
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { pickerTarget = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun DarkModeOptionRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
