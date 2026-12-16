/*
 * kPhotos, a fork of Photos for Proton (Copyright (C) 2026 Akoos <https://akoos.eu>,
 * https://github.com/gitakoos/proton-photos).
 *
 * This file is part of kPhotos.
 *
 * kPhotos is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 3 as
 * published by the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */


package ch.eigerone.kphotos.presentation.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ch.eigerone.kphotos.R
import ch.eigerone.kphotos.presentation.common.PrimaryButton
import ch.eigerone.kphotos.presentation.theme.Bg0
import ch.eigerone.kphotos.presentation.theme.FgDim
import ch.eigerone.kphotos.presentation.theme.FgMute
import ch.eigerone.kphotos.presentation.theme.FgPrimary

/**
 * Sign in to Infomaniak kDrive: an API token and the drive id, then the folder the photo library goes under.
 * The token is typed or pasted here; it is not kept in saved instance state.
 */
@Composable
fun KDriveSignInScreen(onBack: () -> Unit, viewModel: KDriveSignInViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg0)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(stringResource(R.string.kdrive_signin_title), color = FgPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        when (state.step) {
            KDriveSignInState.Step.CREDENTIALS -> Credentials(state, viewModel::connect, onBack)
            KDriveSignInState.Step.FOLDER -> Folders(state, viewModel)
        }
        state.error?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(
                    when (it) {
                        KDriveSignInError.BAD_INPUT -> R.string.kdrive_signin_error_input
                        KDriveSignInError.BAD_TOKEN -> R.string.kdrive_signin_error_token
                        KDriveSignInError.FAILED -> R.string.kdrive_signin_error_failed
                    },
                ),
                color = FgPrimary,
                fontSize = 13.sp,
            )
            state.detail?.let { d -> Text(d, color = FgDim, fontSize = 11.sp, lineHeight = 15.sp) }
        }
    }
}

@Composable
private fun ColumnScope.Credentials(state: KDriveSignInState, onConnect: (String, String) -> Unit, onBack: () -> Unit) {
    // Not rememberSaveable for the token: saved state could end up in a backup or a crash report.
    var token by androidx.compose.runtime.remember { mutableStateOf("") }
    var drive by rememberSaveable { mutableStateOf("") }
    Text(stringResource(R.string.kdrive_signin_help), color = FgMute, fontSize = 14.sp, lineHeight = 21.sp)
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = token,
        onValueChange = { token = it },
        label = { Text(stringResource(R.string.kdrive_signin_token)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = drive,
        onValueChange = { drive = it.filter(Char::isDigit) },
        label = { Text(stringResource(R.string.kdrive_signin_drive)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.kdrive_signin_plain_notice), color = FgDim, fontSize = 12.sp, lineHeight = 18.sp)
    Spacer(Modifier.weight(1f))
    PrimaryButton(
        label = stringResource(R.string.kdrive_signin_connect),
        onClick = { onConnect(token, drive) },
        enabled = !state.busy,
        loading = state.busy,
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.kdrive_signin_back), color = FgMute)
    }
}

@Composable
private fun ColumnScope.Folders(state: KDriveSignInState, vm: KDriveSignInViewModel) {
    var newName by rememberSaveable { mutableStateOf("") }
    val here = state.path.joinToString(" / ") { it.name }.ifEmpty { state.driveName }
    Text(stringResource(R.string.kdrive_signin_folder_help), color = FgMute, fontSize = 14.sp, lineHeight = 21.sp)
    Spacer(Modifier.height(8.dp))
    Text(here, color = FgPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    if (state.path.isNotEmpty()) {
        TextButton(onClick = vm::up, enabled = !state.busy) { Text(stringResource(R.string.kdrive_signin_up), color = FgMute) }
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(state.folders, key = { it.id }) { folder ->
            Text(
                folder.name,
                color = FgPrimary,
                fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !state.busy) { vm.open(folder) }
                    .padding(vertical = 12.dp),
            )
        }
    }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text(stringResource(R.string.kdrive_signin_new_folder)) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = { vm.createHere(newName); newName = "" },
            enabled = newName.isNotBlank() && !state.busy,
        ) { Text(stringResource(R.string.kdrive_signin_create)) }
    }
    Spacer(Modifier.height(8.dp))
    PrimaryButton(
        label = stringResource(R.string.kdrive_signin_use_folder),
        onClick = vm::finish,
        enabled = !state.busy && state.path.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    )
}
