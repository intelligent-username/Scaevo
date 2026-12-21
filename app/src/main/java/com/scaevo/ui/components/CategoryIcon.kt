package com.scaevo.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

// Direct references let R8 keep just the vectors used here. No font, files or network lookup.
@Composable
internal fun CategoryIcon(
    symbol: String?, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary
) {
    val image = when (symbol) {
        "Work" -> Icons.Filled.Work
        "People" -> Icons.Filled.People
        "Play" -> Icons.Filled.PlayCircle
        "Games" -> Icons.Filled.SportsEsports
        "Wallet" -> Icons.Filled.AccountBalanceWallet
        "Music" -> Icons.Filled.MusicNote
        "Reading" -> Icons.Filled.MenuBook
        "Photos" -> Icons.Filled.PhotoCamera
        "Travel" -> Icons.Filled.Explore
        "Learning" -> Icons.Filled.School
        "Health" -> Icons.Filled.Favorite
        "Shopping" -> Icons.Filled.ShoppingCart
        "Tools" -> Icons.Filled.Build
        "Star" -> Icons.Filled.Star
        else -> Icons.Filled.Folder
    }
    Icon(image, contentDescription = null, modifier = modifier.size(28.dp), tint = tint)
}
