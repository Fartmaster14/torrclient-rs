package com.torrclient.rs.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.torrclient.rs.ui.theme.CinemaColors

enum class TvNavTab(val label: String, val icon: ImageVector) {
    LIBRARY("Библиотека", Icons.Rounded.VideoLibrary),
    SERVER("Сервер", Icons.Rounded.Dns),
    SETTINGS("Настройки", Icons.Rounded.Settings),
}

@Composable
fun TvTopPillBar(
    selectedTab: TvNavTab,
    activeProfileName: String,
    serverOnline: Boolean,
    onSelectTab: (TvNavTab) -> Unit,
    onOpenServer: () -> Unit,
    modifier: Modifier = Modifier,
    canFocus: Boolean = true,
) {
    val profileTextStyle = remember {
        TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
    val selectedTabTextStyle = remember {
        TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val unselectedTabTextStyle = remember {
        TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp, vertical = 8.dp)
            .focusProperties {
                onEnter = { if (!canFocus) cancelFocusChange() }
            }
            .focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "TorrClient",
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = CinemaColors.TextPrimary,
            maxLines = 1,
        )

        Row(
            modifier = Modifier
                .background(CinemaColors.BgSurface, CircleShape)
                .border(1.dp, CinemaColors.BorderSubtle, CircleShape)
                .padding(4.dp)
                .focusRestorer()
                .focusGroup(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TvNavTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val isTabFocused = remember { mutableStateOf(false) }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .onFocusChanged { isTabFocused.value = it.isFocused }
                        .focusProperties { this.canFocus = canFocus }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectTab(tab) },
                        )
                        .drawBehind {
                            val radius = CornerRadius(size.height / 2f, size.height / 2f)
                            val fillColor = when {
                                isTabFocused.value -> CinemaColors.AccentPure
                                selected -> CinemaColors.BgSurfaceRaised
                                else -> Color.Transparent
                            }
                            if (fillColor != Color.Transparent) {
                                drawRoundRect(color = fillColor, cornerRadius = radius)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = tab.icon,
                            contentDescription = tab.label,
                            tint = when {
                                isTabFocused.value -> CinemaColors.BgCanvas
                                selected -> CinemaColors.TextPrimary
                                else -> CinemaColors.TextSecondary
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        BasicText(
                            text = tab.label,
                            style = if (selected) selectedTabTextStyle else unselectedTabTextStyle,
                            color = {
                                when {
                                    isTabFocused.value -> CinemaColors.BgCanvas
                                    selected -> CinemaColors.TextPrimary
                                    else -> CinemaColors.TextSecondary
                                }
                            },
                            maxLines = 1,
                        )
                        if (tab == TvNavTab.SERVER) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(
                                        if (serverOnline) CinemaColors.StatusOnline else CinemaColors.StatusError,
                                        CircleShape,
                                    ),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .width(24.dp)
                            .height(2.dp)
                            .background(
                                if (selected) CinemaColors.AccentPure else Color.Transparent,
                                RoundedCornerShape(1.dp),
                            ),
                    )
                }
            }
        }

        val isProfileFocused = remember { mutableStateOf(false) }
        Row(
            modifier = Modifier
                .onFocusChanged { isProfileFocused.value = it.isFocused }
                .focusProperties { this.canFocus = canFocus }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenServer,
                )
                .drawBehind {
                    val radius = CornerRadius(size.height / 2f, size.height / 2f)
                    val focused = isProfileFocused.value
                    drawRoundRect(
                        color = if (focused) CinemaColors.AccentPure else CinemaColors.BgSurface,
                        cornerRadius = radius,
                    )
                    if (!focused) {
                        val strokePx = 1.dp.toPx()
                        val halfStroke = strokePx / 2f
                        drawRoundRect(
                            color = CinemaColors.BorderSubtle,
                            topLeft = Offset(halfStroke, halfStroke),
                            size = Size(size.width - strokePx, size.height - strokePx),
                            cornerRadius = radius,
                            style = Stroke(width = strokePx),
                        )
                    }
                }
                .widthIn(max = 220.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(
                        if (serverOnline) CinemaColors.StatusOnline else CinemaColors.StatusError,
                        CircleShape,
                    ),
            )
            BasicText(
                text = activeProfileName,
                style = profileTextStyle,
                color = {
                    if (isProfileFocused.value) CinemaColors.BgCanvas else CinemaColors.TextPrimary
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
