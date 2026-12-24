package com.gebetszeiten.app

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Google Sans (SIL Open Font License, Text in assets/GoogleSans-OFL.txt). Fehlende Zeichen, z. B. Chinesisch, kommen vom Handy. */
val GSans = FontFamily(
    Font(R.font.gsans_regular, FontWeight.Normal),
    Font(R.font.gsans_medium, FontWeight.Medium),
    Font(R.font.gsans_semibold, FontWeight.SemiBold),
    Font(R.font.gsans_bold, FontWeight.Bold)
)

/** Alle Material-Stile in Google Sans; der Standardtext ohne den breiten Buchstabenabstand von Material. */
internal val AppType: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = GSans), displayMedium = displayMedium.copy(fontFamily = GSans),
        displaySmall = displaySmall.copy(fontFamily = GSans), headlineLarge = headlineLarge.copy(fontFamily = GSans),
        headlineMedium = headlineMedium.copy(fontFamily = GSans), headlineSmall = headlineSmall.copy(fontFamily = GSans),
        titleLarge = titleLarge.copy(fontFamily = GSans), titleMedium = titleMedium.copy(fontFamily = GSans),
        titleSmall = titleSmall.copy(fontFamily = GSans), bodyLarge = bodyLarge.copy(fontFamily = GSans, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontFamily = GSans), bodySmall = bodySmall.copy(fontFamily = GSans),
        labelLarge = labelLarge.copy(fontFamily = GSans), labelMedium = labelMedium.copy(fontFamily = GSans),
        labelSmall = labelSmall.copy(fontFamily = GSans)
    )
}
