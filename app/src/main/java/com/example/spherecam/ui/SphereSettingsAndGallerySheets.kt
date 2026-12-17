package com.example.spherecam.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.spherecam.math.SphereTarget
import com.example.spherecam.stitching.SavedSphereMedia
import com.example.spherecam.stitching.SphereOutputResolution
import com.example.ui.theme.ObservatoryBorder
import com.example.ui.theme.ObservatoryNavy
import com.example.ui.theme.ObservatorySlate
import com.example.ui.theme.ObservatorySlateElevated
import com.example.ui.theme.SphereError
import com.example.ui.theme.SphereTeal
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SphereSettingsSheet(
    selectedResolution: SphereOutputResolution,
    featureAlignmentEnabled: Boolean,
    autoCaptureEnabled: Boolean,
    onSelectResolution: (SphereOutputResolution) -> Unit,
    onToggleFeatureAlignment: (Boolean) -> Unit,
    onToggleAutoCapture: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ObservatorySlate,
        contentColor = TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
            )

            HorizontalDivider(color = ObservatoryBorder)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.settings_resolution_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = SphereTeal,
                )
                SphereOutputResolution.entries.forEach { res ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectResolution(res) }
                            .minimumInteractiveComponentSize()
                            .padding(vertical = 4.dp)
                            .testTag("resolution_option_${res.width}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedResolution == res,
                            onClick = { onSelectResolution(res) },
                            colors = RadioButtonDefaults.colors(selectedColor = SphereTeal),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = res.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                        )
                    }
                }
            }

            HorizontalDivider(color = ObservatoryBorder)

            SettingSwitchRow(
                title = stringResource(R.string.settings_auto_capture_label),
                description = stringResource(R.string.settings_auto_capture_desc),
                checked = autoCaptureEnabled,
                onCheckedChange = onToggleAutoCapture,
                testTag = "switch_auto_capture",
            )

            SettingSwitchRow(
                title = stringResource(R.string.settings_alignment_label),
                description = stringResource(R.string.settings_alignment_desc),
                checked = featureAlignmentEnabled,
                onCheckedChange = onToggleFeatureAlignment,
                testTag = "switch_feature_alignment",
            )
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ObservatoryNavy,
                checkedTrackColor = SphereTeal,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SphereGallerySheet(
    items: List<SavedSphereMedia>,
    onSelectSphere: (SavedSphereMedia) -> Unit,
    onDeleteSphere: (SavedSphereMedia) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ObservatorySlate,
        contentColor = TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.gallery_title),
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
            )

            HorizontalDivider(color = ObservatoryBorder)

            if (items.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = stringResource(R.string.gallery_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(items, key = { it.uri.toString() }) { item ->
                        Surface(
                            color = ObservatorySlateElevated,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, ObservatoryBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSphere(item) }
                                .minimumInteractiveComponentSize(),
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Public,
                                    contentDescription = null,
                                    tint = SphereTeal,
                                    modifier = Modifier.size(28.dp),
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                    )
                                    val dateStr = DateFormat.getDateTimeInstance(
                                        DateFormat.MEDIUM,
                                        DateFormat.SHORT,
                                    ).format(Date(item.dateAddedSec * 1000L))
                                    Text(
                                        text = "${item.width} × ${item.height} · $dateStr",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteSphere(item) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Delete ${item.displayName}",
                                        tint = SphereError.copy(alpha = 0.85f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TargetCoverageRetakeSheet(
    targets: List<SphereTarget>,
    onMarkForRetake: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val grouped = targets
        .groupBy { it.elevationDeg.roundToInt() }
        .entries
        .sortedByDescending { it.key }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = ObservatorySlate,
        contentColor = TextPrimary,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Target Coverage & Retake",
                style = MaterialTheme.typography.headlineSmall,
                color = TextPrimary,
            )
            Text(
                text = "Tap any captured angle below to clear it and retake that spot.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )

            HorizontalDivider(color = ObservatoryBorder)

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(grouped, key = { it.key }) { (elevDeg, ringTargets) ->
                    val ringLabel = when (elevDeg) {
                        90 -> "Zenith (+90°)"
                        -90 -> "Nadir (-90°)"
                        0 -> "Horizon (0°)"
                        else -> if (elevDeg > 0) "Upper (+${elevDeg}°)" else "Lower (${elevDeg}°)"
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "$ringLabel · ${ringTargets.count { it.isCaptured }}/${ringTargets.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SphereTeal,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ringTargets.forEach { target ->
                                FilterChip(
                                    selected = target.isCaptured,
                                    onClick = {
                                        if (target.isCaptured) {
                                            onMarkForRetake(target.id)
                                        }
                                    },
                                    enabled = target.isCaptured,
                                    label = {
                                        Text(
                                            text = "${target.azimuthDeg.roundToInt()}°",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (target.isCaptured) {
                                                Icons.Filled.CheckCircle
                                            } else {
                                                Icons.Outlined.RadioButtonUnchecked
                                            },
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SphereTeal.copy(alpha = 0.20f),
                                        selectedLabelColor = SphereTeal,
                                        selectedLeadingIconColor = SphereTeal,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
