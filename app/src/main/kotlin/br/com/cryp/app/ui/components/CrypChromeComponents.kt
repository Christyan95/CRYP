package br.com.cryp.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import br.com.cryp.app.R
import br.com.cryp.app.ui.theme.CrypTokens

/**
 * Icone vetorial puro do CRYP (Conceito A — Monograma C + Fechadura em cromo escovado),
 * 100% sem fundo e sem moldura, carregado direto de `res/drawable/ic_cryp_logo.xml`.
 */
@Composable
fun CrypChromeEmblem(
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_cryp_logo),
        contentDescription = "CRYP",
        modifier = modifier.size(size),
    )
}

/**
 * Botao primario em cromo escovado (Geometria A — 2dp, alto contraste preto sobre metal).
 */
@Composable
fun ChromePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(CrypTokens.SharpShape)
            .background(
                brush = if (enabled) CrypTokens.ChromeButtonBrush else CrypTokens.ChromeSubtleSurfaceBrush,
            )
            .border(
                width = 1.dp,
                brush = if (enabled) CrypTokens.ChromeBorderBrush else CrypTokens.ChromeSubtleSurfaceBrush,
                shape = CrypTokens.SharpShape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) CrypTokens.ObsidianVoid else CrypTokens.TextMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = text.uppercase(),
                color = if (enabled) CrypTokens.ObsidianVoid else CrypTokens.TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
            )
        }
    }
}

/**
 * Botao secundario tecnico em carbono fosco com borda 1dp (ou perigo em carmesim).
 */
@Composable
fun ObsidianActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    danger: Boolean = false,
    accentBorder: Boolean = false,
) {
    val fgColor = if (danger) CrypTokens.CrimsonDanger else CrypTokens.TextPlatinum
    val bgColor = if (danger) CrypTokens.CrimsonContainer else CrypTokens.GunmetalSurface

    Box(
        modifier = modifier
            .height(44.dp)
            .clip(CrypTokens.SharpShape)
            .background(bgColor)
            .then(
                if (accentBorder && !danger) {
                    Modifier.border(1.dp, CrypTokens.ChromeBorderBrush, CrypTokens.SharpShape)
                } else {
                    Modifier.border(
                        1.dp,
                        if (danger) CrypTokens.CrimsonDanger.copy(alpha = 0.55f) else CrypTokens.HairlineStrong,
                        CrypTokens.SharpShape,
                    )
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = text.uppercase(),
                color = fgColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.9.sp,
            )
        }
    }
}

/**
 * Botao icone compacto quadrado (38dp) para barras de navegacao superiores.
 */
@Composable
fun ChromeIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = CrypTokens.ChromeBright,
    highlighted: Boolean = false,
) {
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CrypTokens.SharpShape)
            .background(if (highlighted) CrypTokens.SlateElevated else CrypTokens.CarbonSurface)
            .then(
                if (highlighted) {
                    Modifier.border(1.dp, CrypTokens.ChromeBorderBrush, CrypTokens.SharpShape)
                } else {
                    Modifier.border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Selo tecnico discreto ("OFFLINE • ZERO PERMISSOES • XCHACHA20") com micro-LED esmeralda.
 */
@Composable
fun SecuritySealBadge(
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CrypTokens.SharpShape)
            .background(CrypTokens.CarbonSurface)
            .border(1.dp, CrypTokens.HairlineMuted, CrypTokens.SharpShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(CrypTokens.EmeraldSeal),
        )
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            letterSpacing = 1.0.sp,
            color = CrypTokens.TextTitanium,
        )
    }
}

/**
 * Banner do Clipboard com barra de progresso decrescente (15s - RN-14) e acao rapida "LIMPAR".
 */
@Composable
fun ClipboardProgressBanner(
    secondsRemaining: Int,
    onClearNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = (secondsRemaining.coerceIn(0, 15)) / 15f
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(CrypTokens.GunmetalSurface)
            .border(1.dp, CrypTokens.HairlineStrong),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = CrypIcons.Copy,
                    contentDescription = null,
                    tint = CrypTokens.ChromeSpecular,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "CLIPBOARD LIMPA EM ${secondsRemaining.toString().padStart(2, '0')}S",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    letterSpacing = 0.8.sp,
                    color = CrypTokens.ChromeBright,
                )
            }
            Text(
                text = "LIMPAR AGORA",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = CrypTokens.ChromeSpecular,
                modifier = Modifier
                    .clickable(onClick = onClearNow)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(CrypTokens.ObsidianVoid),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .fillMaxHeight()
                    .background(CrypTokens.ChromeButtonBrush),
            )
        }
    }
}

/**
 * Linha divisoria fina 1dp em aco escovado.
 */
@Composable
fun ChromeHairlineDivider(
    metallic: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (metallic) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CrypTokens.ChromeBorderBrush),
        )
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CrypTokens.HairlineMuted),
        )
    }
}

/**
 * Mensagem de erro estruturada em painel carmesim sobrio.
 */
@Composable
fun CrypErrorStrip(
    message: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CrypTokens.SharpShape)
            .background(CrypTokens.CrimsonContainer)
            .border(1.dp, CrypTokens.CrimsonDanger.copy(alpha = 0.55f), CrypTokens.SharpShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .background(CrypTokens.CrimsonDanger),
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = message,
            color = CrypTokens.CrimsonDanger,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
