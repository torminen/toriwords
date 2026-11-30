package com.toriwords.designsystem

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/** Small top app bar (ui.md §1): ← (or ✕ in a full-screen dialog), a title, actions. `backLabel` is the TalkBack label of the icon. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToriTopBar(
    title: String,
    onBack: () -> Unit,
    backLabel: String,
    icon: ImageVector = Icons.AutoMirrored.Filled.ArrowBack,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(icon, contentDescription = backLabel) }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = LocalToriColors.current.background),
    )
}
