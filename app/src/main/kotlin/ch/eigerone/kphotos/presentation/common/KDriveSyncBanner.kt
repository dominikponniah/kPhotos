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


package ch.eigerone.kphotos.presentation.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import ch.eigerone.kphotos.R
import ch.eigerone.kphotos.data.repository.kdrive.KDriveSyncArea
import ch.eigerone.kphotos.data.repository.kdrive.KDriveSyncReport
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class KDriveSyncBannerViewModel @Inject constructor(private val report: KDriveSyncReport) : ViewModel() {
    val failures = report.failures
    fun dismiss() = report.dismiss()
}

/**
 * A bar at the top that names every part of the kDrive sync that failed, with the error text, until the user
 * closes it or the part succeeds. Shows nothing while all is well.
 */
@Composable
fun KDriveSyncBanner(modifier: Modifier = Modifier, viewModel: KDriveSyncBannerViewModel = hiltViewModel()) {
    val failures by viewModel.failures.collectAsState()
    if (failures.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(8.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.kdrive_sync_failed_title), style = MaterialTheme.typography.titleSmall)
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    failures.forEach { (area, text) ->
                        val label = when (area) {
                            KDriveSyncArea.Timeline -> R.string.kdrive_sync_area_timeline
                            KDriveSyncArea.Albums -> R.string.kdrive_sync_area_albums
                            KDriveSyncArea.Order -> R.string.kdrive_sync_area_order
                            KDriveSyncArea.Labels -> R.string.kdrive_sync_area_labels
                        }
                        Text("${stringResource(label)}: $text", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                TextButton(onClick = viewModel::dismiss) { Text(stringResource(R.string.kdrive_sync_dismiss)) }
            }
        }
    }
}
