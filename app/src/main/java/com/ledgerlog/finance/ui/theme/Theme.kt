package com.ledgerlog.finance.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.toColorInt
import com.ledgerlog.finance.data.model.AppThemeMode
import com.ledgerlog.finance.data.model.BudgetStatus

object LedgerColors {
    val VaultRose = Color(0xFFF43F5E)       // Signature LedgerLog accent #F43F5E
    val RoseBright = Color(0xFFFDA4AF)
    val RoseDark = Color(0xFFBE123C)
    val Emerald = Color(0xFF10B981)
    val Teal = Color(0xFF14B8A6)
    val Amber = Color(0xFFF59E0B)
    val Sky = Color(0xFF38BDF8)
    val Violet = Color(0xFFA855F7)
    val Slate = Color(0xFF94A3B8)
    val RedAlert = Color(0xFFEF4444)

    val OledSurface = Color(0xFF070305)
    val OledCard = Color(0xFF0E070A)
    val OledBorder = Color(0xFF311420)

    fun forBudgetStatus(status: BudgetStatus): Color = when (status) {
        BudgetStatus.ON_TRACK -> Emerald
        BudgetStatus.FAST_PACE -> Amber
        BudgetStatus.OVERSPENT -> RedAlert
        BudgetStatus.NO_BUDGET -> Slate
    }

    fun parseHex(hex: String, fallback: Color = VaultRose): Color = runCatching {
        Color(hex.toColorInt())
    }.getOrDefault(fallback)
}

private val OledColorScheme = darkColorScheme(
    primary = LedgerColors.VaultRose,
    onPrimary = Color(0xFF2C020B),
    primaryContainer = Color(0xFF3D0C1B),
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = LedgerColors.Emerald,
    onSecondary = Color(0xFF002116),
    secondaryContainer = Color(0xFF063123),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = LedgerColors.Violet,
    onTertiary = Color(0xFF21003A),
    background = Color.Black,
    onBackground = Color(0xFFFAF2F4),
    surface = Color.Black,
    onSurface = Color(0xFFFAF2F4),
    surfaceVariant = LedgerColors.OledCard,
    onSurfaceVariant = Color(0xFFBBA5AC),
    outline = LedgerColors.OledBorder,
    error = LedgerColors.RedAlert
)

private val DarkColorScheme = darkColorScheme(
    primary = LedgerColors.VaultRose,
    onPrimary = Color(0xFF2C020B),
    primaryContainer = Color(0xFF4B1224),
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = LedgerColors.Emerald,
    onSecondary = Color(0xFF002116),
    secondaryContainer = Color(0xFF0B3B2B),
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = LedgerColors.Violet,
    background = Color(0xFF10090C),
    onBackground = Color(0xFFFAF2F4),
    surface = Color(0xFF170E12),
    onSurface = Color(0xFFFAF2F4),
    surfaceVariant = Color(0xFF22141A),
    onSurfaceVariant = Color(0xFFC0ABB1),
    outline = Color(0xFF3E222E),
    error = LedgerColors.RedAlert
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFFE11D48),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4E6),
    onPrimaryContainer = Color(0xFF4C0519),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFF7C3AED),
    background = Color(0xFFFFF8F9),
    onBackground = Color(0xFF1C1014),
    surface = Color.White,
    onSurface = Color(0xFF1C1014),
    surfaceVariant = Color(0xFFFCECEF),
    onSurfaceVariant = Color(0xFF5C444B),
    outline = Color(0xFFE4CBD1),
    error = Color(0xFFDC2626)
)

@Composable
fun LedgerLogTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()

    val colors = when (themeMode) {
        AppThemeMode.OLED_BLACK -> OledColorScheme
        AppThemeMode.DARK -> DarkColorScheme
        AppThemeMode.LIGHT -> LightColorScheme
        AppThemeMode.SYSTEM -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (systemDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (systemDark) DarkColorScheme else LightColorScheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
