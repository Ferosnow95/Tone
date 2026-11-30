package app.spaceeq.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import app.spaceeq.R

/** Google Sans Flex (SIL Open Font License 1.1, see licenses/GoogleSansFlex-OFL.txt), bundled as one variable font. */
@OptIn(ExperimentalTextApi::class)
val GoogleSansFlex = FontFamily(
    listOf(
        FontWeight.Normal to 400, FontWeight.Medium to 500, FontWeight.SemiBold to 600, FontWeight.Bold to 700,
    ).map { (w, v) -> Font(R.font.google_sans_flex, w, variationSettings = FontVariation.Settings(FontVariation.weight(v))) },
)

fun toneTypography(): Typography {
    val d = Typography()
    return d.copy(
        displayLarge = d.displayLarge.copy(fontFamily = GoogleSansFlex), displayMedium = d.displayMedium.copy(fontFamily = GoogleSansFlex), displaySmall = d.displaySmall.copy(fontFamily = GoogleSansFlex),
        headlineLarge = d.headlineLarge.copy(fontFamily = GoogleSansFlex), headlineMedium = d.headlineMedium.copy(fontFamily = GoogleSansFlex), headlineSmall = d.headlineSmall.copy(fontFamily = GoogleSansFlex),
        titleLarge = d.titleLarge.copy(fontFamily = GoogleSansFlex), titleMedium = d.titleMedium.copy(fontFamily = GoogleSansFlex), titleSmall = d.titleSmall.copy(fontFamily = GoogleSansFlex),
        bodyLarge = d.bodyLarge.copy(fontFamily = GoogleSansFlex), bodyMedium = d.bodyMedium.copy(fontFamily = GoogleSansFlex), bodySmall = d.bodySmall.copy(fontFamily = GoogleSansFlex),
        labelLarge = d.labelLarge.copy(fontFamily = GoogleSansFlex), labelMedium = d.labelMedium.copy(fontFamily = GoogleSansFlex), labelSmall = d.labelSmall.copy(fontFamily = GoogleSansFlex),
    )
}
