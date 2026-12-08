package dev.mattdev0.celldeck.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.mattdev0.celldeck.ui.OnboardingUiState
import dev.mattdev0.celldeck.ui.components.DeckCard
import dev.mattdev0.celldeck.ui.components.PillBadge
import dev.mattdev0.celldeck.ui.components.rememberExpandedSheetState

@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onHostChange: (String) -> Unit,
    onProbe: () -> Unit,
    onNameChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CellTower,
                        contentDescription = null,
                        modifier = Modifier.padding(12.dp).size(28.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "CellDeck",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "ZLT 5G/4G Router Console",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AddRouterFormContent(
                state = state,
                onHostChange = onHostChange,
                onProbe = onProbe,
                onNameChange = onNameChange,
                onUsernameChange = onUsernameChange,
                onPasswordChange = onPasswordChange,
                onSave = onSave,
                onCancel = null,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddRouterModalSheet(
    state: OnboardingUiState,
    onDismiss: () -> Unit,
    onHostChange: (String) -> Unit,
    onProbe: () -> Unit,
    onNameChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    val sheetState = rememberExpandedSheetState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (state.editingProfileId != null) "Edit Router" else "Connect Router",
                style = MaterialTheme.typography.titleLarge,
            )
            AddRouterFormContent(
                state = state,
                onHostChange = onHostChange,
                onProbe = onProbe,
                onNameChange = onNameChange,
                onUsernameChange = onUsernameChange,
                onPasswordChange = onPasswordChange,
                onSave = onSave,
                onCancel = onDismiss,
            )
        }
    }
}

@Composable
private fun AddRouterFormContent(
    state: OnboardingUiState,
    onHostChange: (String) -> Unit,
    onProbe: () -> Unit,
    onNameChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: (() -> Unit)?,
) {
    var showPassword by remember { mutableStateOf(false) }
    // Seeded from the view model when the form opens (empty for a new router, the saved one when editing).
    val passwordState = remember(state.editingProfileId) { TextFieldState(state.passwordInput) }
    LaunchedEffect(passwordState) {
        snapshotFlow { passwordState.text.toString() }.collect(onPasswordChange)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = state.hostInput,
            onValueChange = onHostChange,
            label = { Text("Router Gateway IP") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(
            onClick = onProbe,
            enabled = !state.probing && state.hostInput.isNotBlank(),
            modifier = Modifier.padding(top = 6.dp),
        ) {
            if (state.probing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.Search, contentDescription = "Detect", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Detect")
            }
        }
    }

    state.probeResult?.let { probe ->
        DeckCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append(probe.boardType)
                            if (probe.iduModel.isNotBlank()) append(" + ${probe.iduModel}")
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val subtitle = listOfNotNull(
                        probe.operatorName.takeIf { it.isNotBlank() },
                        probe.networkType.takeIf { it.isNotBlank() },
                        probe.firmwareVersion.takeIf { it.isNotBlank() }?.let { "fw $it" },
                    ).joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (probe.operatorName.isNotBlank()) {
                    PillBadge(text = probe.operatorName)
                }
            }
        }
    }

    state.probeError?.let { err ->
        Text(
            text = err,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    OutlinedTextField(
        value = state.nameInput,
        onValueChange = onNameChange,
        label = { Text("Profile Name") },
        placeholder = { Text("e.g. Home 5G") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedTextField(
        value = state.usernameInput,
        onValueChange = onUsernameChange,
        label = { Text("Login Username") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    OutlinedSecureTextField(
        state = passwordState,
        label = { Text("Router Password") },
        textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
                Icon(
                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (showPassword) "Hide password" else "Show password",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )

    state.saveError?.let { err ->
        Text(
            text = err,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }

    Spacer(Modifier.height(4.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        if (onCancel != null) {
            TextButton(onClick = onCancel) {
                Text("Cancel")
            }
            Spacer(Modifier.width(8.dp))
        }
        Button(
            onClick = onSave,
            enabled = !state.saving && state.hostInput.isNotBlank() && state.passwordInput.isNotEmpty(),
            modifier = if (onCancel == null) Modifier.fillMaxWidth() else Modifier,
        ) {
            if (state.saving) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
                Text("Connecting...")
            } else {
                Text("Verify & Connect", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
