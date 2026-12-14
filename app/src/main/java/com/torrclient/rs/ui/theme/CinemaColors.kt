package com.torrclient.rs.ui.theme

import androidx.compose.ui.graphics.Color

object CinemaColors {
    val BgCanvas        = Color(0xFF0B0D11) // Primary background
    val BgSurface       = Color(0xFF141820) // Cards, panels, BottomSheet, NavRail
    val BgSurfaceRaised = Color(0xFF1C222D) // Focused rows, chips, text fields
    val BgOverlay       = Color(0xD90B0D11) // 85% dim overlay for preload/sheets

    val BorderSubtle    = Color(0x14FFFFFF) // 8% white hairline border
    val BorderFocus     = Color(0xFFFFFFFF) // 100% white TV focus border

    val TextPrimary     = Color(0xFFF3F5F8) // Primary text
    val TextSecondary   = Color(0xFF9AA4B2) // Metadata, subtitles
    val TextMuted       = Color(0xFF636D7E) // Hints, raw filenames

    val AccentPure      = Color(0xFFFFFFFF) // Primary CTA pills (#0B0D11 text on white)
    val AccentBrand     = Color(0xFF4F8CFF) // Progress bars, active chips, buffer bar
    val AccentBrandSoft = Color(0x264F8CFF) // 15% tint for badges

    val StatusOnline    = Color(0xFF22C55E) // Online / seeds / watched
    val StatusBuffering = Color(0xFFF59E0B) // Preload / buffering
    val StatusError     = Color(0xFFEF4444) // Error / offline / destructive
}
