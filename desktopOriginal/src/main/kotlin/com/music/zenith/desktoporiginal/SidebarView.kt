package com.music.zenith.desktoporiginal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

private val AppleEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Push/Reflow Sidebar rendered as the left sibling inside a top-level Row:
 * Smoothly slides & pushes main content cleanly without inner text/layout jitter.
 */
@Composable
fun SidebarView(
    session: ZenithSessionState,
    onLoadNewReleases: () -> Unit,
) {
    val sidebarWidth by animateDpAsState(
        targetValue = if (session.sidebarOpen) 244.dp else 0.dp,
        animationSpec = tween(durationMillis = 280, easing = AppleEaseOut),
    )

    if (sidebarWidth <= 1.dp) return

    Box(
        modifier = Modifier
            .width(sidebarWidth)
            .fillMaxHeight()
            .clipToBounds()
            .padding(start = 12.dp, top = 28.dp, bottom = 12.dp),
        contentAlignment = Alignment.TopStart,
    ) {
        Column(
            modifier = Modifier
                .wrapContentWidth(align = Alignment.End, unbounded = true)
                .width(232.dp)
                .fillMaxHeight()
                .liquidGlass(
                    hazeState = session.mainHaze,
                    shape = RoundedCornerShape(22.dp),
                    tint = Color(0xFF141418),
                    tintAlpha = 0.16f,
                    blurRadius = 12.dp,
                    elevation = 14.dp,
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Zenith", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                IconButton(
                    onClick = { session.sidebarOpen = false },
                    modifier = Modifier.size(30.dp).glassJelly().pcHoverHighlight(CircleShape),
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ViewSidebar,
                        contentDescription = "Collapse Sidebar",
                        tint = Color.White.copy(alpha = 0.82f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Navigation order: Search -> Home -> New (clean, without duplicate Search input box!)
            SidebarNavItem("Search", Icons.Rounded.Search, session.page == Page.SEARCH) {
                session.closeOverlays()
                session.page = Page.SEARCH
            }
            SidebarNavItem("Home", Icons.Rounded.Home, session.page == Page.HOME) {
                session.closeOverlays()
                session.page = Page.HOME
            }
            SidebarNavItem("New", Icons.Rounded.GridView, session.page == Page.NEW) {
                session.closeOverlays()
                session.page = Page.NEW
                onLoadNewReleases()
            }

            HorizontalDivider(color = Color.White.copy(alpha = 0.14f), modifier = Modifier.padding(vertical = 4.dp))

            SidebarNavItem("Equalizer (${session.eqPreset})", Icons.Rounded.Equalizer, session.activeOverlay == ActiveOverlay.EQ_10BAND) {
                session.toggleOverlay(ActiveOverlay.EQ_10BAND)
            }
            SidebarNavItem("Audio Pipeline", Icons.Rounded.GraphicEq, false) {
                session.closeOverlays()
                session.showPipelineDialog = true
            }
            SidebarNavItem(
                if (session.signedIn) "YouTube Signed In ✓" else "Sign In YouTube",
                Icons.Rounded.AccountCircle,
                false,
            ) {
                session.closeOverlays()
                session.showLoginDialog = true
            }

            Spacer(Modifier.weight(1f))

            // Bottom-left PC Settings button replacing raw AI Engine green text
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassJelly(pressScale = 1.03f)
                    .pcHoverHighlight(RoundedCornerShape(14.dp), Color.White.copy(alpha = 0.12f))
                    .background(
                        if (session.showSettingsDialog) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
                        RoundedCornerShape(14.dp),
                    )
                    .border(0.65.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(14.dp))
                    .clickable {
                        session.closeOverlays()
                        session.showSettingsDialog = true
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = if (session.showSettingsDialog) AppleRed else Color.White, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Settings", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (session.engineConnected) Color(0xFF34D399) else Color(0xFFFF453A)),
                        )
                        Text(
                            "${session.pcSettings.performanceProfile.label} · ${if (session.engineConnected) session.deviceName.uppercase() else "Offline"}",
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = 10.5.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarNavItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassJelly(pressScale = 1.03f)
            .pcHoverHighlight(RoundedCornerShape(10.dp))
            .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) AppleRed else Color(0xFFB4B4BC), modifier = Modifier.size(19.dp))
        Text(
            label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

/**
 * Apple Music / iPadOS Floating Top-Center Pill (`Ref_CenterPlayerBar_Hybrid_dot.png`):
 * Appears smoothly at Top-Center whenever Sidebar is collapsed (`!session.sidebarOpen`),
 * even before any track starts playing, so Sidebar toggle & Home/New/Search are always centered & reachable.
 */
@Composable
fun FloatingCenterNavPill(
    session: ZenithSessionState,
    onLoadNewReleases: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = !session.sidebarOpen && !session.playerOpen,
        modifier = modifier,
        enter = slideInHorizontally(
            initialOffsetX = { -it / 3 },
            animationSpec = tween(durationMillis = 280, easing = AppleEaseOut),
        ) + scaleIn(initialScale = 0.92f, animationSpec = tween(240, easing = AppleEaseOut)) + fadeIn(tween(220)),
        exit = slideOutHorizontally(
            targetOffsetX = { -it / 3 },
            animationSpec = tween(durationMillis = 200, easing = AppleEaseOut),
        ) + scaleOut(targetScale = 0.92f, animationSpec = tween(180)) + fadeOut(tween(160)),
    ) {
        val selectedIdx = when (session.page) {
            Page.HOME -> 0
            Page.NEW -> 1
            Page.SEARCH -> 2
        }
        val pillPos by animateFloatAsState(
            targetValue = selectedIdx.toFloat(),
            animationSpec = spring(dampingRatio = 0.82f, stiffness = 750f),
        )
        val travelDelta = abs(selectedIdx.toFloat() - pillPos).coerceIn(0f, 1f)
        val pillLiftX by animateFloatAsState(
            targetValue = travelDelta,
            animationSpec = spring(dampingRatio = 0.6f, stiffness = 250f),
        )
        val pillLiftY by animateFloatAsState(
            targetValue = travelDelta,
            animationSpec = spring(dampingRatio = 0.7f, stiffness = 250f),
        )
        val tabWidth = 94.dp

        Row(
            modifier = Modifier
                .liquidGlass(
                    hazeState = session.mainHaze,
                    shape = CircleShape,
                    tint = Color(0xFF141418),
                    tintAlpha = 0.16f,
                    blurRadius = 12.dp,
                    elevation = 14.dp,
                )
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Re-open Left Sidebar toggle icon (exact Ref_CenterPlayerBar_Hybrid_dot left slot)
            IconButton(
                onClick = {
                    session.closeOverlays()
                    session.sidebarOpen = true
                },
                modifier = Modifier
                    .size(34.dp)
                    .glassJelly(pressScale = 1.06f)
                    .pcHoverHighlight(CircleShape, Color.White.copy(alpha = 0.14f)),
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.ViewSidebar,
                    contentDescription = "Open Sidebar",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }

            // Zenith GlassSelectionPill traveling lens indicator behind tabs
            Box(modifier = Modifier.height(34.dp)) {
                Box(
                    modifier = Modifier
                        .offset(x = tabWidth * pillPos)
                        .width(tabWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            scaleX = 1f + pillLiftX * 0.14f
                            scaleY = 1f - pillLiftY * 0.05f
                        }
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f))
                        .border(
                            width = 0.6.dp,
                            brush = Brush.linearGradient(
                                0.00f to Color.White.copy(alpha = 0.55f),
                                0.25f to Color.White.copy(alpha = 0f),
                                0.75f to Color.White.copy(alpha = 0f),
                                1.00f to Color.White.copy(alpha = 0.38f),
                            ),
                            shape = CircleShape,
                        ),
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    CenterPillTab(
                        label = "Home",
                        selected = session.page == Page.HOME,
                        modifier = Modifier.width(tabWidth).fillMaxHeight(),
                        onClick = {
                            session.closeOverlays()
                            session.page = Page.HOME
                        },
                    )
                    CenterPillTab(
                        label = "New",
                        selected = session.page == Page.NEW,
                        modifier = Modifier.width(tabWidth).fillMaxHeight(),
                        onClick = {
                            session.closeOverlays()
                            session.page = Page.NEW
                            onLoadNewReleases()
                        },
                    )
                    CenterPillTab(
                        label = "Search",
                        icon = Icons.Rounded.Search,
                        selected = session.page == Page.SEARCH,
                        modifier = Modifier.width(tabWidth).fillMaxHeight(),
                        onClick = {
                            session.closeOverlays()
                            session.page = Page.SEARCH
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CenterPillTab(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .glassJelly(pressScale = 1.04f)
            .clip(CircleShape)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (selected) AppleRed else Color.White.copy(alpha = 0.90f),
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
