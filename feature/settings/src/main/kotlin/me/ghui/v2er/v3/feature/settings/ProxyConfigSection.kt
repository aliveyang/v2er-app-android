package me.ghui.v2er.v3.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v3.core.model.ProxyType

@Composable
internal fun ProxyConfigSection(
    switchTitle: String,
    proxyEnabled: Boolean,
    proxyType: ProxyType,
    proxyHost: String,
    proxyPortText: String,
    proxyHostError: String?,
    proxyPortError: String?,
    isSaving: Boolean,
    onProxyEnabledChange: (Boolean) -> Unit,
    onProxyTypeChange: (ProxyType) -> Unit,
    onProxyHostChange: (String) -> Unit,
    onProxyPortChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    switchSubtitle: String? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = switchTitle,
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (!switchSubtitle.isNullOrBlank()) {
                    Text(
                        text = switchSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = proxyEnabled,
                onCheckedChange = onProxyEnabledChange,
                enabled = !isSaving,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProxyType.entries.forEach { type ->
                FilterChip(
                    selected = proxyType == type,
                    onClick = { onProxyTypeChange(type) },
                    enabled = proxyEnabled && !isSaving,
                    label = { Text(type.name) },
                )
            }
        }

        OutlinedTextField(
            value = proxyHost,
            onValueChange = onProxyHostChange,
            label = { Text("代理主机") },
            placeholder = { Text("127.0.0.1 或 ::1") },
            singleLine = true,
            enabled = proxyEnabled && !isSaving,
            isError = proxyHostError != null,
            supportingText = proxyHostError?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = proxyPortText,
            onValueChange = onProxyPortChange,
            label = { Text("代理端口") },
            placeholder = { Text("1 - 65535，例如 7890") },
            singleLine = true,
            enabled = proxyEnabled && !isSaving,
            isError = proxyPortError != null,
            supportingText = proxyPortError?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
