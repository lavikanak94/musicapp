package com.mochy.android.ui.components

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mochy.android.online.AccountProfile
import com.mochy.android.ui.HeroEase
import com.mochy.android.ui.theme.InterFontFamily
import com.mochy.android.online.ArtworkLoader

@Composable
private fun AccountAvatarCircle(
    avatarUrl: String,
    displayName: String,
    signedIn: Boolean,
    size: Dp,
    borderColor: Color = Color.White.copy(alpha = 0.24f),
) {
    val bmp by produceState<Bitmap?>(
        initialValue = if (avatarUrl.isNotEmpty()) ArtworkLoader.getMemoryCached(avatarUrl, 192) else null,
        avatarUrl,
    ) {
        if (value == null && avatarUrl.isNotEmpty()) {
            value = ArtworkLoader.load(avatarUrl, maxDimPx = 192)
        }
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        val currentBmp = bmp
        if (currentBmp != null) {
            Image(
                bitmap = currentBmp.asImageBitmap(),
                contentDescription = "Account avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (signedIn && displayName.isNotBlank()) {
            Text(
                text = displayName.trim().first().uppercase(),
                color = Color.White,
                fontFamily = InterFontFamily,
                fontSize = (size.value * 0.42f).sp,
                fontWeight = FontWeight.Bold,
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Account",
                tint = Color.White.copy(alpha = 0.86f),
                modifier = Modifier.size(size * 0.56f),
            )
        }
    }
}

@Composable
fun HomeAccountAvatarButton(
    avatarUrl: String,
    displayName: String,
    signedIn: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AccountAvatarCircle(
            avatarUrl = avatarUrl,
            displayName = displayName,
            signedIn = signedIn,
            size = 36.dp,
            borderColor = Color.White.copy(alpha = 0.26f),
        )
    }
}

@Composable
fun SwitchAccountPopoverOverlay(
    visible: Boolean,
    signedIn: Boolean,
    accountName: String,
    accountHandle: String,
    accountAvatarUrl: String,
    accounts: List<AccountProfile>,
    selectedAccountIndex: Int,
    onDismiss: () -> Unit,
    onSelectAccount: (Int) -> Unit,
    onAddAccount: () -> Unit,
    onManageAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (visible) {
        BackHandler(onBack = onDismiss)
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150, easing = HeroEase)),
        exit = fadeOut(tween(120, easing = HeroEase)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.36f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(170, easing = HeroEase)) + scaleIn(
            initialScale = 0.92f,
            transformOrigin = TransformOrigin(1f, 0f),
            animationSpec = tween(170, easing = HeroEase),
        ),
        exit = fadeOut(tween(120, easing = HeroEase)) + scaleOut(
            targetScale = 0.94f,
            transformOrigin = TransformOrigin(1f, 0f),
            animationSpec = tween(120, easing = HeroEase),
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(top = 56.dp, end = 16.dp, start = 16.dp),
            contentAlignment = Alignment.TopEnd,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 260.dp, max = 304.dp)
                    .fillMaxWidth(0.82f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xE60B0B0B))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .padding(vertical = 14.dp),
            ) {
                Text(
                    text = "Switch account",
                    color = Color.White,
                    fontFamily = InterFontFamily,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 18.dp),
                )
                if (signedIn && accountHandle.isNotBlank()) {
                    Text(
                        text = accountHandle,
                        color = Color.White.copy(alpha = 0.56f),
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))

                if (signedIn) {
                    val listToShow = if (accounts.isNotEmpty()) {
                        accounts
                    } else {
                        listOf(
                            AccountProfile(
                                name = accountName.ifEmpty { "YouTube Music" },
                                handle = accountHandle,
                                isSelected = true,
                                avatarUrl = accountAvatarUrl,
                            ),
                        )
                    }
                    listToShow.forEachIndexed { idx, profile ->
                        val isActive = if (accounts.isNotEmpty()) {
                            idx == selectedAccountIndex || (selectedAccountIndex !in accounts.indices && profile.isSelected)
                        } else {
                            true
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (accounts.isNotEmpty() && !isActive) {
                                        onSelectAccount(idx)
                                    }
                                    onDismiss()
                                }
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AccountAvatarCircle(
                                avatarUrl = profile.avatarUrl.ifEmpty { if (isActive) accountAvatarUrl else "" },
                                displayName = profile.name,
                                signedIn = true,
                                size = 40.dp,
                                borderColor = Color.White.copy(alpha = 0.18f),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.name.ifEmpty { "YouTube Music" },
                                    color = Color.White,
                                    fontFamily = InterFontFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (profile.handle.isNotBlank()) {
                                    Text(
                                        text = profile.handle,
                                        color = Color.White.copy(alpha = 0.56f),
                                        fontFamily = InterFontFamily,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Active account",
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDismiss()
                                onAddAccount()
                            }
                            .padding(horizontal = 18.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AccountAvatarCircle(
                            avatarUrl = "",
                            displayName = "",
                            signedIn = false,
                            size = 40.dp,
                            borderColor = Color.White.copy(alpha = 0.18f),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Not signed in",
                                color = Color.White,
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Tap to connect YouTube Music",
                                color = Color.White.copy(alpha = 0.56f),
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                HorizontalDivider(
                    color = Color.White.copy(alpha = 0.10f),
                    thickness = 0.75.dp,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                Spacer(Modifier.height(4.dp))

                AccountPopoverActionRow(
                    icon = Icons.Rounded.Add,
                    label = "Add account",
                    onClick = {
                        onDismiss()
                        onAddAccount()
                    },
                )
                AccountPopoverActionRow(
                    icon = Icons.Rounded.Close,
                    label = "Manage accounts",
                    onClick = {
                        onDismiss()
                        onManageAccounts()
                    },
                )
                AccountPopoverActionRow(
                    icon = Icons.Rounded.Settings,
                    label = "Settings",
                    onClick = {
                        onDismiss()
                        onOpenSettings()
                    },
                )
            }
        }
    }
}

@Composable
private fun AccountPopoverActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier.size(21.dp),
        )
        Text(
            text = label,
            color = Color.White,
            fontFamily = InterFontFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
