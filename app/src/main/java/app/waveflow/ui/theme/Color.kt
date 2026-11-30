package app.waveflow.ui.theme

import androidx.compose.ui.graphics.Color

/*
 * Ce qui reste des deux matières de WaveFlow 2.0 — Fluid Editorial (sombre)
 * et Liquid Aurora Glass (clair) — une fois Sonic Editorial posé sur toute
 * l'application (lot 0, `SonicColors.kt`).
 *
 * Les couleurs de page, d'encre et d'accent sont celles de Sonic. Restent ici
 * les seules valeurs que les anciens composants lisent encore pour leur
 * **dessin** propre : la lumière du lecteur, le liseré et le reflet du verre,
 * la ligne de lumière. Elles disparaissent avec [WaveFlowMaterial], au lot 9.
 *
 * Les valeurs sont recopiées des documents de référence côté bureau
 * (`WaveFlow/docs/design/fluid-editorial.md`, `liquid-aurora-glass.md`).
 */

// ── Fluid Editorial (sombre) ────────────────────────────────────────────────

/** `glow` — la lumière de la pochette, par défaut le vert de la marque assombri. */
val FluidGlow = Color(0xFF1F5A48)

/** `glow-deep` — la seconde nappe de lumière. */
val FluidGlowDeep = Color(0xFF0F2B22)

// ── Liquid Aurora Glass, clair ──────────────────────────────────────────────

/** `glow` — la lumière de la pochette en clair, par défaut un bleu de glace. */
val LiquidGlow = Color(0xFF9FB8EE)

/** `glow-deep` en clair : une lavande. */
val LiquidGlowDeep = Color(0xFFC9BDF6)

// Les teintes pastel de l'aurore : le lecteur en tire ses trois nappes de
// lumière, **jamais** le texte ni les actions.

/** Lavande — la première nappe. */
val LiquidLavender = Color(0xFFCFC3FA)

/** Glace — la deuxième nappe. */
val LiquidIce = Color(0xFFC4DCFB)

/** Menthe — la troisième nappe. */
val LiquidMint = Color(0xFFC0ECD5)

// Les paliers profonds de deux teintes : ceux que le document pose sur le
// verre clair là où une teinte doit se voir, et non seulement colorer l'air —
// la ligne de lumière du lecteur.

/** Aqua profond — le départ de la ligne de lumière. */
val LiquidAquaDeep = Color(0xFF3FA9AD)

/** Lavande profonde — le milieu de la ligne de lumière, et son halo. */
val LiquidLavenderDeep = Color(0xFF7C6AD6)

/** Le liseré du verre : la lumière que prend le bord d'une plaque, blanc 80 %. */
val LiquidGlassRim = Color(0xCCFFFFFF)

/**
 * Le filet de lumière sur le bord haut de l'action principale en Liquid
 * (« inset 0 1px 0 rgb(255 255 255 / 0.35) »), blanc 35 %.
 */
val GlassTopLight = Color(0x59FFFFFF)

// ── Communs aux deux matières ───────────────────────────────────────────────

/**
 * La pastille sous l'icône d'une pilule d'accent (`.fe-cta__icon`), noir
 * 14 % : elle assombrit l'accent, quel qu'il soit, sans nouvelle couleur.
 */
val AccentIconShade = Color(0x24000000)
