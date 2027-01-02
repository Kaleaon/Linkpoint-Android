package app.linkpoint.viewer.ui

import android.graphics.Rect
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowLayoutInfo
import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowPostureTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private class FakeFoldingFeature(
        override val state: FoldingFeature.State,
        override val orientation: FoldingFeature.Orientation,
        override val isSeparating: Boolean,
        override val occlusionType: FoldingFeature.OcclusionType = FoldingFeature.OcclusionType.NONE,
        override val bounds: Rect = Rect(),
    ) : FoldingFeature

    @Test
    fun classifyFoldingFeature_classifiesFlatTabletopAndBookPostures() {
        val horizontalHinge = HingeBoundsPx(left = 0, top = 1104, right = 1812, bottom = 1104)
        val verticalHinge = HingeBoundsPx(left = 906, top = 0, right = 906, bottom = 2176)

        val flat =
            classifyFoldingFeature(
                isHalfOpened = false,
                isSeparating = false,
                isHorizontal = true,
                bounds = horizontalHinge,
            )
        assertEquals(DevicePostureKind.FLAT, flat.kind)
        assertFalse(flat.isSeparating)
        assertFalse(flat.isTabletop)
        assertFalse(flat.isBook)
        assertNull(flat.hingeBoundsPx)

        val tabletop =
            classifyFoldingFeature(
                isHalfOpened = true,
                isSeparating = true,
                isHorizontal = true,
                bounds = horizontalHinge,
            )
        assertEquals(DevicePostureKind.TABLETOP, tabletop.kind)
        assertTrue(tabletop.isSeparating)
        assertTrue(tabletop.isTabletop)
        assertFalse(tabletop.isBook)
        assertEquals(horizontalHinge, tabletop.hingeBoundsPx)

        val book =
            classifyFoldingFeature(
                isHalfOpened = true,
                isSeparating = true,
                isHorizontal = false,
                bounds = verticalHinge,
            )
        assertEquals(DevicePostureKind.BOOK, book.kind)
        assertTrue(book.isSeparating)
        assertTrue(book.isBook)
        assertFalse(book.isTabletop)
        assertEquals(verticalHinge, book.hingeBoundsPx)
    }

    @Test
    fun classifyWindowLayoutInfo_handlesNonFoldableFlatTabletopAndBookFeatures() {
        val nonFoldable = classifyWindowLayoutInfo(WindowLayoutInfo(emptyList()))
        assertEquals(WindowPostureState.FLAT, nonFoldable)

        val flatLayout =
            WindowLayoutInfo(
                listOf(
                    FakeFoldingFeature(
                        state = FoldingFeature.State.FLAT,
                        orientation = FoldingFeature.Orientation.HORIZONTAL,
                        isSeparating = false,
                    ),
                ),
            )
        assertEquals(WindowPostureState.FLAT, classifyWindowLayoutInfo(flatLayout))

        val tabletopLayout =
            WindowLayoutInfo(
                listOf(
                    FakeFoldingFeature(
                        state = FoldingFeature.State.HALF_OPENED,
                        orientation = FoldingFeature.Orientation.HORIZONTAL,
                        isSeparating = true,
                        occlusionType = FoldingFeature.OcclusionType.NONE,
                    ),
                ),
            )
        val tabletop = classifyWindowLayoutInfo(tabletopLayout)
        assertEquals(DevicePostureKind.TABLETOP, tabletop.kind)
        assertTrue(tabletop.isTabletop)
        assertNotNull(tabletop.hingeBoundsPx)
        assertEquals(FoldingFeature.OcclusionType.NONE, tabletop.occlusionType)
        assertEquals(FoldingFeature.State.HALF_OPENED, tabletop.foldState)
        assertFalse(tabletop.isOccluding)

        val bookLayout =
            WindowLayoutInfo(
                listOf(
                    FakeFoldingFeature(
                        state = FoldingFeature.State.HALF_OPENED,
                        orientation = FoldingFeature.Orientation.VERTICAL,
                        isSeparating = true,
                        occlusionType = FoldingFeature.OcclusionType.NONE,
                    ),
                ),
            )
        val book = classifyWindowLayoutInfo(bookLayout)
        assertEquals(DevicePostureKind.BOOK, book.kind)
        assertTrue(book.isBook)
        assertNotNull(book.hingeBoundsPx)
        assertEquals(FoldingFeature.OcclusionType.NONE, book.occlusionType)
        assertEquals(FoldingFeature.State.HALF_OPENED, book.foldState)
        assertFalse(book.isOccluding)

        val opaqueFlatHingeLayout =
            WindowLayoutInfo(
                listOf(
                    FakeFoldingFeature(
                        state = FoldingFeature.State.FLAT,
                        orientation = FoldingFeature.Orientation.VERTICAL,
                        isSeparating = true,
                        occlusionType = FoldingFeature.OcclusionType.FULL,
                        bounds = Rect(350, 0, 370, 900),
                    ),
                ),
            )
        val opaqueFlatHinge = classifyWindowLayoutInfo(opaqueFlatHingeLayout)
        assertEquals(DevicePostureKind.BOOK, opaqueFlatHinge.kind)
        assertTrue(opaqueFlatHinge.isBook)
        assertTrue(opaqueFlatHinge.isOccluding)
        assertEquals(FoldingFeature.OcclusionType.FULL, opaqueFlatHinge.occlusionType)
        assertEquals(FoldingFeature.State.FLAT, opaqueFlatHinge.foldState)

        val opaqueHalfOpenedLayout =
            WindowLayoutInfo(
                listOf(
                    FakeFoldingFeature(
                        state = FoldingFeature.State.HALF_OPENED,
                        orientation = FoldingFeature.Orientation.VERTICAL,
                        isSeparating = true,
                        occlusionType = FoldingFeature.OcclusionType.FULL,
                        bounds = Rect(350, 0, 370, 900),
                    ),
                ),
            )
        val opaqueHalfOpened = classifyWindowLayoutInfo(opaqueHalfOpenedLayout)
        assertEquals(DevicePostureKind.BOOK, opaqueHalfOpened.kind)
        assertTrue(opaqueHalfOpened.isBook)
        assertTrue(opaqueHalfOpened.isOccluding)
        assertEquals(FoldingFeature.OcclusionType.FULL, opaqueHalfOpened.occlusionType)
        assertEquals(FoldingFeature.State.HALF_OPENED, opaqueHalfOpened.foldState)
    }

    @Test
    fun shouldUseWideNavChrome_suppressesTabletopDefersBookBelow840dpAndPreservesFlatTablets() {
        val bookPosture =
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(350, 0, 370, 900),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.NONE,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
        val tabletopPosture =
            WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 440, 720, 460),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.NONE,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
        val opaqueTabletopPosture =
            WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 440, 1024, 460),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
        val nonSeparatingTabletopPosture =
            WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 440, 720, 460),
                isSeparating = false,
                occlusionType = FoldingFeature.OcclusionType.NONE,
                foldState = FoldingFeature.State.FLAT,
            )

        // Flat viewports defer the wide rail below 840dp (matching book posture) so 600-839dp
        // flat foldables keep full horizontal width for two-pane splits.
        assertFalse(shouldUseWideNavChrome(599.9f, WindowPostureState.FLAT))
        assertFalse(shouldUseWideNavChrome(600f, WindowPostureState.FLAT))
        assertFalse(shouldUseWideNavChrome(719.9f, WindowPostureState.FLAT))
        assertFalse(shouldUseWideNavChrome(720f, WindowPostureState.FLAT))
        assertFalse(shouldUseWideNavChrome(839.9f, WindowPostureState.FLAT))
        assertTrue(shouldUseWideNavChrome(840f, WindowPostureState.FLAT))

        // Separating tabletop foldables always suppress the wide rail regardless of viewport width.
        for (posture in listOf(tabletopPosture, opaqueTabletopPosture)) {
            assertFalse(shouldUseWideNavChrome(599.9f, posture))
            assertFalse(shouldUseWideNavChrome(719.9f, posture))
            assertFalse(shouldUseWideNavChrome(720f, posture))
            assertFalse(shouldUseWideNavChrome(840f, posture))
            assertFalse(shouldUseWideNavChrome(1024f, posture))
            assertFalse(shouldUseWideNavChrome(1440f, posture))
        }

        // Non-separating tabletop features are not active tabletop postures and keep flat thresholds.
        assertFalse(nonSeparatingTabletopPosture.isTabletop)
        assertFalse(shouldUseWideNavChrome(720f, nonSeparatingTabletopPosture))
        assertTrue(shouldUseWideNavChrome(840f, nonSeparatingTabletopPosture))

        // Book-posture foldables below 840dp defer the wide rail to compact bottom navigation.
        assertFalse(shouldUseWideNavChrome(600f, bookPosture))
        assertFalse(shouldUseWideNavChrome(720f, bookPosture))
        assertFalse(shouldUseWideNavChrome(839.9f, bookPosture))
        assertTrue(shouldUseWideNavChrome(840f, bookPosture))
        assertTrue(shouldUseWideNavChrome(1024f, bookPosture))

        // classifyLinkpointWindowClass.useWideRail delegates to the same book and tabletop rules.
        assertFalse(classifyLinkpointWindowClass(widthDp = 720f, heightDp = 900f, posture = bookPosture).useWideRail)
        assertTrue(classifyLinkpointWindowClass(widthDp = 840f, heightDp = 900f, posture = bookPosture).useWideRail)
        val wideTabletopClass = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 800f, posture = tabletopPosture)
        assertFalse(wideTabletopClass.useWideRail)
        assertEquals(SplitCockpitMode.TABLETOP, wideTabletopClass.splitMode)
    }

    @Test
    fun resolveMinHingeGapDp_distinguishesOpaquePhysicalHingesFromFlexibleCreases() {
        val flexibleBook =
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(360, 0, 360, 900),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.NONE,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
        val opaqueBook =
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(350, 0, 370, 900),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.FLAT,
            )
        assertEquals(COMPACT_MIN_CREASE_GAP_DP, resolveMinHingeGapDp(flexibleBook), 0.01f)
        assertEquals(DEFAULT_MIN_CREASE_GAP_DP, resolveMinHingeGapDp(opaqueBook), 0.01f)
    }

    @Test
    fun resolveSplitCockpitMode_usesOrientationAwareRulesForFlatAndEnablesPosturesBelow840dp() {
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(412f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(599.9f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(600f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(673f, WindowPostureState.FLAT, availHeightDp = 841f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(720f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(800f, WindowPostureState.FLAT, availHeightDp = 800f))
        assertEquals(
            SplitCockpitMode.PORTRAIT_STACKED,
            resolveSplitCockpitMode(768f, WindowPostureState.FLAT, availHeightDp = 1024f),
        )
        assertEquals(
            SplitCockpitMode.PORTRAIT_STACKED,
            resolveSplitCockpitMode(800f, WindowPostureState.FLAT, availHeightDp = 1280f),
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(840f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(1200f, WindowPostureState.FLAT))

        val tabletop =
            WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 1000, 1800, 1000),
                isSeparating = true,
            )
        assertEquals(SplitCockpitMode.TABLETOP, resolveSplitCockpitMode(600f, tabletop))
        assertEquals(SplitCockpitMode.TABLETOP, resolveSplitCockpitMode(960f, tabletop))

        val book =
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(900, 0, 900, 2100),
                isSeparating = true,
            )
        assertEquals(SplitCockpitMode.BOOK, resolveSplitCockpitMode(600f, book))
        assertEquals(SplitCockpitMode.BOOK, resolveSplitCockpitMode(960f, book))
    }

    @Test
    fun splitCockpitMode_isDockedSplitCockpitExcludesNoneAndDesktopFloaters() {
        val expectedDockedModes = setOf(
            SplitCockpitMode.WIDE_HORIZONTAL,
            SplitCockpitMode.PORTRAIT_STACKED,
            SplitCockpitMode.TABLETOP,
            SplitCockpitMode.BOOK,
        )
        assertFalse(SplitCockpitMode.NONE.isDockedSplitCockpit)
        assertFalse(SplitCockpitMode.DESKTOP_FLOATERS.isDockedSplitCockpit)
        for (mode in SplitCockpitMode.entries) {
            assertEquals(
                "Unexpected isDockedSplitCockpit value for $mode",
                mode in expectedDockedModes,
                mode.isDockedSplitCockpit,
            )
        }
    }

    @Test
    fun classifyLinkpointWindowClass_coversPhonesFoldablesTabletsAndPostures() {
        // Phone (360x800dp)
        val phone = classifyLinkpointWindowClass(widthDp = 360f, heightDp = 800f)
        assertEquals(WindowOrientation.PORTRAIT, phone.orientation)
        assertTrue(phone.isCompactPhone)
        assertFalse(phone.useWideRail)
        assertFalse(phone.useTabletHud)
        assertFalse(phone.allowSplitCockpit)
        assertFalse(phone.allowNonWorldSplit)
        assertFalse(phone.allowLoginSplit)
        assertTrue(phone.collapseHeaderActions)
        assertEquals(AdaptiveSheetTier.COMPACT, phone.adaptiveSheetTier)
        assertEquals(SplitCockpitMode.NONE, phone.splitMode)

        // Landscape phone (800x360dp): wide rail deferred below 840dp; compact height (< 480dp) blocks tablet HUD and split
        val landscapePhone = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 360f)
        assertEquals(WindowOrientation.LANDSCAPE, landscapePhone.orientation)
        assertFalse(landscapePhone.isCompactPhone)
        assertFalse(landscapePhone.useWideRail)
        assertFalse(landscapePhone.useTabletHud)
        assertFalse(landscapePhone.allowSplitCockpit)
        assertFalse(landscapePhone.allowNonWorldSplit)
        assertFalse(landscapePhone.allowLoginSplit)
        assertFalse(landscapePhone.collapseHeaderActions)
        assertEquals(AdaptiveSheetTier.TABLET, landscapePhone.adaptiveSheetTier)
        assertEquals(SplitCockpitMode.NONE, landscapePhone.splitMode)

        // Flat unfolded foldables (673x841dp, 720x900dp, 800x800dp): wide rail deferred below 840dp,
        // horizontal two-pane split active across World, non-world hosts, and login.
        val foldable673 = classifyLinkpointWindowClass(widthDp = 673f, heightDp = 841f)
        assertEquals(WindowOrientation.PORTRAIT, foldable673.orientation)
        assertFalse(foldable673.isCompactPhone)
        assertFalse(foldable673.useWideRail)
        assertTrue(foldable673.allowSplitCockpit)
        assertTrue(foldable673.allowNonWorldSplit)
        assertTrue(foldable673.allowLoginSplit)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, foldable673.splitMode)

        val foldableOpen = classifyLinkpointWindowClass(widthDp = 720f, heightDp = 900f)
        assertEquals(WindowOrientation.PORTRAIT, foldableOpen.orientation)
        assertFalse(foldableOpen.isCompactPhone)
        assertFalse(foldableOpen.useWideRail)
        assertFalse(foldableOpen.useTabletHud)
        assertTrue(foldableOpen.allowSplitCockpit)
        assertTrue(foldableOpen.allowNonWorldSplit)
        assertTrue(foldableOpen.allowLoginSplit)
        assertFalse(foldableOpen.collapseHeaderActions)
        assertEquals(AdaptiveSheetTier.TABLET, foldableOpen.adaptiveSheetTier)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, foldableOpen.splitMode)

        val foldable800Square = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 800f)
        assertEquals(WindowOrientation.SQUARE, foldable800Square.orientation)
        assertFalse(foldable800Square.useWideRail)
        assertTrue(foldable800Square.allowSplitCockpit)
        assertTrue(foldable800Square.allowNonWorldSplit)
        assertTrue(foldable800Square.allowLoginSplit)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, foldable800Square.splitMode)

        // Portrait tablets (768x1024dp and 800x1280dp): wide rail deferred below 840dp, uncollapsed headers, portrait stacked split
        val portraitTablet768 = classifyLinkpointWindowClass(widthDp = 768f, heightDp = 1024f)
        assertEquals(WindowOrientation.PORTRAIT, portraitTablet768.orientation)
        assertTrue(portraitTablet768.isPortraitTablet)
        assertFalse(portraitTablet768.isCompactPhone)
        assertFalse(portraitTablet768.useWideRail)
        assertFalse(portraitTablet768.useTabletHud)
        assertTrue(portraitTablet768.allowSplitCockpit)
        assertTrue(portraitTablet768.allowNonWorldSplit)
        assertTrue(portraitTablet768.allowLoginSplit)
        assertFalse(portraitTablet768.collapseHeaderActions)
        assertEquals(AdaptiveSheetTier.TABLET, portraitTablet768.adaptiveSheetTier)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, portraitTablet768.splitMode)

        val portraitTablet800 = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 1280f)
        assertEquals(WindowOrientation.PORTRAIT, portraitTablet800.orientation)
        assertTrue(portraitTablet800.isPortraitTablet)
        assertFalse(portraitTablet800.useWideRail)
        assertTrue(portraitTablet800.useTabletHud)
        assertTrue(portraitTablet800.allowSplitCockpit)
        assertTrue(portraitTablet800.allowNonWorldSplit)
        assertTrue(portraitTablet800.allowLoginSplit)
        assertFalse(portraitTablet800.collapseHeaderActions)
        assertEquals(AdaptiveSheetTier.TABLET, portraitTablet800.adaptiveSheetTier)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, portraitTablet800.splitMode)

        // Portrait tablet at 1.5x font scale collapses header actions while preserving splits
        val portraitTabletLargeFont = classifyLinkpointWindowClass(
            widthDp = 800f,
            heightDp = 1280f,
            fontScale = 1.5f,
        )
        assertTrue(portraitTabletLargeFont.collapseHeaderActions)
        assertTrue(portraitTabletLargeFont.allowSplitCockpit)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, portraitTabletLargeFont.splitMode)

        // Landscape tablets (1024x768dp and 1280x800dp)
        for ((w, h) in listOf(1024f to 768f, 1280f to 800f)) {
            val tablet = classifyLinkpointWindowClass(widthDp = w, heightDp = h)
            assertEquals(WindowOrientation.LANDSCAPE, tablet.orientation)
            assertFalse(tablet.isCompactPhone)
            assertTrue(tablet.useWideRail)
            assertTrue(tablet.useTabletHud)
            assertTrue(tablet.allowSplitCockpit)
            assertTrue(tablet.allowNonWorldSplit)
            assertTrue(tablet.allowLoginSplit)
            assertFalse(tablet.collapseHeaderActions)
            assertEquals(AdaptiveSheetTier.DESKTOP, tablet.adaptiveSheetTier)
            assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, tablet.splitMode)
        }

        // BOOK and TABLETOP separating postures override flat dimension thresholds
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(300, 0, 320, 900),
            isSeparating = true,
        )
        val bookClass = classifyLinkpointWindowClass(widthDp = 600f, heightDp = 900f, posture = bookPosture)
        assertTrue(bookClass.allowSplitCockpit)
        assertTrue(bookClass.allowNonWorldSplit)
        assertTrue(bookClass.allowLoginSplit)
        assertEquals(SplitCockpitMode.BOOK, bookClass.splitMode)

        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(0, 400, 600, 420),
            isSeparating = true,
        )
        val tabletopClass = classifyLinkpointWindowClass(widthDp = 600f, heightDp = 800f, posture = tabletopPosture)
        assertTrue(tabletopClass.allowSplitCockpit)
        assertTrue(tabletopClass.allowNonWorldSplit)
        assertTrue(tabletopClass.allowLoginSplit)
        assertEquals(SplitCockpitMode.TABLETOP, tabletopClass.splitMode)
    }

    @Test
    fun resolveSplitCockpitMode_gatesFlatHorizontalSplitByPostRailWidthAndPreservesPortraitStacked() {
        val portrait768 = classifyLinkpointWindowClass(widthDp = 768f, heightDp = 1024f)
        val portrait800 = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 1280f)
        val portrait900 = classifyLinkpointWindowClass(widthDp = 900f, heightDp = 1280f)
        val landscape920 = classifyLinkpointWindowClass(widthDp = 920f, heightDp = 600f)
        val landscape1024 = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 768f)
        val desktop1440 = classifyLinkpointWindowClass(widthDp = 1440f, heightDp = 900f)

        // Portrait tablets with standard (108dp) or Metro (160dp) rails resolve to PORTRAIT_STACKED
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveSplitCockpitMode(portrait768, containerWidthDp = 660f))
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveSplitCockpitMode(portrait768, containerWidthDp = 608f))
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveSplitCockpitMode(portrait800, containerWidthDp = 692f))
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveSplitCockpitMode(portrait800, containerWidthDp = 640f))
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveNonWorldSplitMode(portrait768, containerWidthDp = 608f))
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveNonWorldSplitMode(portrait800, containerWidthDp = 640f))

        // Large portrait tablet (900x1280dp) with rail leaving < 840dp falls back to PORTRAIT_STACKED
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveSplitCockpitMode(portrait900, containerWidthDp = 792f))
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, resolveNonWorldSplitMode(portrait900, containerWidthDp = 740f))

        // 840x840dp and 919x720dp flat foldables with standard (108dp) or Metro (160dp) rails
        // retain WIDE_HORIZONTAL when post-rail width stays >= 600dp.
        val square840 = classifyLinkpointWindowClass(widthDp = 840f, heightDp = 840f)
        assertTrue(square840.useWideRail)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(square840, containerWidthDp = 732f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(square840, containerWidthDp = 732f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(square840, containerWidthDp = 680f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(square840, containerWidthDp = 680f))

        val landscape919 = classifyLinkpointWindowClass(widthDp = 919f, heightDp = 720f)
        assertTrue(landscape919.useWideRail)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(landscape919, containerWidthDp = 811f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(landscape919, containerWidthDp = 811f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(landscape919, containerWidthDp = 759f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(landscape919, containerWidthDp = 759f))

        // Medium landscape window (920x600dp) with wide Metro rail (160dp -> 760dp post-rail >= 600dp) keeps WIDE_HORIZONTAL
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(landscape920, containerWidthDp = 760f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(landscape920, containerWidthDp = 760f))

        // Post-rail width below 600dp drops to single-pane NONE
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(landscape920, containerWidthDp = 599f))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(landscape920, containerWidthDp = 599f))

        // Flat landscape tablet (1024x768dp) with >= 840dp post-rail width keeps WIDE_HORIZONTAL
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(landscape1024, containerWidthDp = 916f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(landscape1024, containerWidthDp = 864f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(landscape1024, containerWidthDp = 864f))

        // Desktop floaters (>= 1440dp) stay unchanged when enabled
        assertEquals(
            SplitCockpitMode.DESKTOP_FLOATERS,
            resolveSplitCockpitMode(desktop1440, desktopFloatersEnabled = true, containerWidthDp = 1280f),
        )

        // Separating BOOK and TABLETOP postures override post-rail width gating
        val bookClass = classifyLinkpointWindowClass(
            widthDp = 720f,
            heightDp = 900f,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(350, 0, 370, 900),
                isSeparating = true,
            ),
        )
        val tabletopClass = classifyLinkpointWindowClass(
            widthDp = 720f,
            heightDp = 900f,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 440, 720, 460),
                isSeparating = true,
            ),
        )
        assertEquals(SplitCockpitMode.BOOK, resolveSplitCockpitMode(bookClass, containerWidthDp = 560f))
        assertEquals(SplitCockpitMode.TABLETOP, resolveSplitCockpitMode(tabletopClass, containerWidthDp = 560f))
    }

    @Test
    fun resolveSplitCockpitMode_routes1440dpFlatToDesktopFloatersWhenEnabledAndPreservesPostures() {
        // Default / disabled keeps 1440dp on WIDE_HORIZONTAL.
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveSplitCockpitMode(1440f, WindowPostureState.FLAT, desktopFloatersEnabled = false),
        )
        // Below 1440dp stays WIDE_HORIZONTAL down to 600dp even when desktopFloatersEnabled is true.
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveSplitCockpitMode(1439.9f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveSplitCockpitMode(840f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveSplitCockpitMode(839.9f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveSplitCockpitMode(600f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        assertEquals(
            SplitCockpitMode.NONE,
            resolveSplitCockpitMode(599.9f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        // Flat >= 1440dp with desktopFloatersEnabled routes to DESKTOP_FLOATERS.
        assertEquals(
            SplitCockpitMode.DESKTOP_FLOATERS,
            resolveSplitCockpitMode(1440f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        assertEquals(
            SplitCockpitMode.DESKTOP_FLOATERS,
            resolveSplitCockpitMode(1920f, WindowPostureState.FLAT, desktopFloatersEnabled = true),
        )
        // Separating foldable postures still take precedence over DESKTOP_FLOATERS.
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(0, 1000, 2000, 1000),
            isSeparating = true,
        )
        val book = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(1000, 0, 1000, 1800),
            isSeparating = true,
        )
        assertEquals(
            SplitCockpitMode.TABLETOP,
            resolveSplitCockpitMode(1600f, tabletop, desktopFloatersEnabled = true),
        )
        assertEquals(
            SplitCockpitMode.BOOK,
            resolveSplitCockpitMode(1600f, book, desktopFloatersEnabled = true),
        )
    }

    @Test
    fun resolveSplitCockpitMode_blocksWideSplitOnCompactHeightLandscapePhones() {
        // Landscape phones: wide width but compact height (< 480dp) stay single-pane.
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(640f, WindowPostureState.FLAT, 360f))
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(800f, WindowPostureState.FLAT, 360f))
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(844f, WindowPostureState.FLAT, 384f))
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(915f, WindowPostureState.FLAT, 412f))
        assertEquals(SplitCockpitMode.NONE, resolveSplitCockpitMode(960f, WindowPostureState.FLAT, 479.9f))

        // Tablet / desktop heights (>= 480dp) preserve WIDE_HORIZONTAL split at >= 840dp width.
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(840f, WindowPostureState.FLAT, 480f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveSplitCockpitMode(1024f, WindowPostureState.FLAT, 768f))

        // Separating foldable postures remain enabled regardless of the flat-screen 480dp guard.
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(0, 400, 1200, 400),
            isSeparating = true,
        )
        val book = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(600, 0, 600, 800),
            isSeparating = true,
        )
        assertEquals(SplitCockpitMode.TABLETOP, resolveSplitCockpitMode(600f, tabletop, 412f))
        assertEquals(SplitCockpitMode.TABLETOP, resolveSplitCockpitMode(960f, tabletop, 412f))
        assertEquals(SplitCockpitMode.BOOK, resolveSplitCockpitMode(600f, book, 412f))
        assertEquals(SplitCockpitMode.BOOK, resolveSplitCockpitMode(960f, book, 412f))
    }

    @Test
    fun classifyWindowLayout_classifiesLandscapePhonesTabletsAndFoldables() {
        val phonePortrait = WindowLayoutClass.DEFAULT
        assertFalse(phonePortrait.isCompactHeight)
        assertFalse(phonePortrait.supportsTwoPane)
        assertFalse(phonePortrait.supportsWideSplit)
        assertFalse(phonePortrait.supportsSideSheet)

        for ((width, height) in listOf(640f to 360f, 800f to 360f, 915f to 412f)) {
            val landscapePhone = classifyWindowLayout(width, height, WindowPostureState.FLAT)
            assertTrue("Expected compact height for ${width}x$height", landscapePhone.isCompactHeight)
            assertFalse("Expected single-pane for ${width}x$height", landscapePhone.supportsTwoPane)
            assertFalse("Expected no wide split for ${width}x$height", landscapePhone.supportsWideSplit)
            assertFalse("Expected no side sheet for ${width}x$height", landscapePhone.supportsSideSheet)
        }

        val narrowPortrait = classifyWindowLayout(599f, 480f, WindowPostureState.FLAT)
        assertFalse(narrowPortrait.isCompactHeight)
        assertFalse(narrowPortrait.supportsTwoPane)
        assertFalse(narrowPortrait.supportsWideSplit)
        assertFalse(narrowPortrait.supportsSideSheet)

        val smallTablet = classifyWindowLayout(600f, 480f, WindowPostureState.FLAT)
        assertFalse(smallTablet.isCompactHeight)
        assertTrue(smallTablet.supportsTwoPane)
        assertFalse(smallTablet.supportsWideSplit)
        assertTrue(smallTablet.supportsSideSheet)

        val wideTablet = classifyWindowLayout(840f, 480f, WindowPostureState.FLAT)
        assertFalse(wideTablet.isCompactHeight)
        assertTrue(wideTablet.supportsTwoPane)
        assertTrue(wideTablet.supportsWideSplit)
        assertTrue(wideTablet.supportsSideSheet)

        val largeTablet = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
        assertFalse(largeTablet.isCompactHeight)
        assertTrue(largeTablet.supportsTwoPane)
        assertTrue(largeTablet.supportsWideSplit)
        assertTrue(largeTablet.supportsSideSheet)

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(600, 0, 600, 1200),
            isSeparating = true,
        )
        val foldableBook = classifyWindowLayout(600f, 900f, bookPosture)
        assertTrue(foldableBook.supportsWideSplit)

        // Compact-height window (700x420dp) blocks two-pane container gating even when width >= 600dp.
        val compactLandscapeWindow = classifyWindowLayout(700f, 420f, WindowPostureState.FLAT)
        assertTrue(compactLandscapeWindow.isCompactHeight)
        assertFalse(compactLandscapeWindow.supportsTwoPaneForContainer(700.dp))
        assertFalse(compactLandscapeWindow.supportsTwoPaneForContainer(600.dp))

        val tallEnoughWindow = classifyWindowLayout(700f, 480f, WindowPostureState.FLAT)
        assertFalse(tallEnoughWindow.isCompactHeight)
        assertTrue(tallEnoughWindow.supportsTwoPaneForContainer(700.dp))
        assertTrue(tallEnoughWindow.supportsTwoPaneForContainer(600.dp))
        assertFalse(tallEnoughWindow.supportsTwoPaneForContainer(599.dp))
    }

    @Test
    fun computeAdaptiveSidePaneWidth_scalesProportionallyWithBoundsAndPrimaryFloor() {
        // FriendsScreen: 38% clamped to 220..340dp with 360dp primary floor.
        val friends600 = computeAdaptiveSidePaneWidth(
            containerWidth = 600.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(228f, friends600.value, 0.01f)
        assertTrue(600f - 1f - friends600.value >= 360f)

        val friends672 = computeAdaptiveSidePaneWidth(
            containerWidth = 672.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(672f * 0.38f, friends672.value, 0.01f)
        assertTrue(friends672.value in 220f..340f)

        val friends900 = computeAdaptiveSidePaneWidth(
            containerWidth = 900.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(340f, friends900.value, 0.01f)

        val friends1000 = computeAdaptiveSidePaneWidth(
            containerWidth = 1000.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(340f, friends1000.value, 0.01f)

        // RecentPeopleScreen & FriendsScreen on 1280dp (~1200dp post-rail) and 1400dp (~1320dp post-rail) tablets.
        val recent1200 = computeAdaptiveSidePaneWidth(
            containerWidth = 1200.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(340f, recent1200.value, 0.01f)

        val recent1320 = computeAdaptiveSidePaneWidth(
            containerWidth = 1320.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(340f, recent1320.value, 0.01f)

        // MapScreen inspector: 42.5% clamped to 240..420dp with 360dp canvas floor and section spacing.
        val mapInner600 = computeAdaptiveSidePaneWidth(
            containerWidth = 576.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(204f, mapInner600.value, 0.01f)
        assertTrue(576f - 12f - mapInner600.value >= 360f)

        val mapInner720 = computeAdaptiveSidePaneWidth(
            containerWidth = 696.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(696f * MAP_INSPECTOR_PANE_WIDTH_FRACTION, mapInner720.value, 0.01f)
        assertTrue(mapInner720.value in 240f..420f)
        assertTrue(696f - 12f - mapInner720.value >= 360f)

        val mapInner840 = computeAdaptiveSidePaneWidth(
            containerWidth = 816.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(816f * MAP_INSPECTOR_PANE_WIDTH_FRACTION, mapInner840.value, 0.01f)
        assertTrue(mapInner840.value in 240f..420f)

        // 1280dp tablet (~1176dp inner width) and 1400dp tablet (~1296dp inner width) cap at 420dp.
        val mapInner1176 = computeAdaptiveSidePaneWidth(
            containerWidth = 1176.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(420f, mapInner1176.value, 0.01f)

        val mapInner1296 = computeAdaptiveSidePaneWidth(
            containerWidth = 1296.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(420f, mapInner1296.value, 0.01f)

        // ChatScreen group roster: 36% clamped to 200..280dp with 370dp primary floor.
        val roster600 = computeAdaptiveSidePaneWidth(
            containerWidth = 600.dp,
            fraction = GROUP_ROSTER_PANE_WIDTH_FRACTION,
            minWidth = GROUP_ROSTER_PANE_MIN_WIDTH,
            maxWidth = GROUP_ROSTER_PANE_MAX_WIDTH,
            minPrimaryWidth = GROUP_TRANSCRIPT_MIN_PRIMARY_WIDTH,
        )
        assertEquals(216f, roster600.value, 0.01f)
        assertTrue(600f - 1f - roster600.value >= 370f)

        val roster672 = computeAdaptiveSidePaneWidth(
            containerWidth = 672.dp,
            fraction = GROUP_ROSTER_PANE_WIDTH_FRACTION,
            minWidth = GROUP_ROSTER_PANE_MIN_WIDTH,
            maxWidth = GROUP_ROSTER_PANE_MAX_WIDTH,
            minPrimaryWidth = GROUP_TRANSCRIPT_MIN_PRIMARY_WIDTH,
        )
        assertEquals(672f * 0.36f, roster672.value, 0.01f)
        assertTrue(roster672.value in 200f..280f)

        val roster900 = computeAdaptiveSidePaneWidth(
            containerWidth = 900.dp,
            fraction = GROUP_ROSTER_PANE_WIDTH_FRACTION,
            minWidth = GROUP_ROSTER_PANE_MIN_WIDTH,
            maxWidth = GROUP_ROSTER_PANE_MAX_WIDTH,
            minPrimaryWidth = GROUP_TRANSCRIPT_MIN_PRIMARY_WIDTH,
        )
        assertEquals(280f, roster900.value, 0.01f)

        val roster1000 = computeAdaptiveSidePaneWidth(
            containerWidth = 1000.dp,
            fraction = GROUP_ROSTER_PANE_WIDTH_FRACTION,
            minWidth = GROUP_ROSTER_PANE_MIN_WIDTH,
            maxWidth = GROUP_ROSTER_PANE_MAX_WIDTH,
            minPrimaryWidth = GROUP_TRANSCRIPT_MIN_PRIMARY_WIDTH,
        )
        assertEquals(280f, roster1000.value, 0.01f)

        // Primary floor caps aggressive fractions to preserve minimum primary width.
        val primaryCapped = computeAdaptiveSidePaneWidth(
            containerWidth = 600.dp,
            fraction = 0.50f,
            minWidth = 220.dp,
            maxWidth = 340.dp,
            minPrimaryWidth = 360.dp,
            dividerWidth = 1.dp,
        )
        assertEquals(239f, primaryCapped.value, 0.01f)

        // Degenerate/zero inputs never throw and stay non-negative.
        assertEquals(
            0f,
            computeAdaptiveSidePaneWidth(
                containerWidth = 0.dp,
                fraction = Float.NaN,
                minWidth = 220.dp,
                maxWidth = 100.dp,
                minPrimaryWidth = 360.dp,
            ).value,
            0.01f,
        )
    }

    @Test
    fun computeHingeSplitGeometry_expandsZeroCreaseAndRespectsPhysicalHingeAndContainerOffset() {
        // Flexible crease (0px) in a container offset by a 160px top bar.
        val crease =
            computeHingeSplitGeometry(
                containerOriginPx = 160f,
                containerSizePx = 2048f,
                hingeStartPx = 1104f,
                hingeEndPx = 1104f,
                minHingeGapPx = 48f,
                minPaneSizePx = 200f,
            )
        assertNotNull(crease)
        assertEquals(920f, crease!!.leadingSizePx, 0.01f)
        assertEquals(48f, crease.hingeGapPx, 0.01f)
        assertEquals(1080f, crease.trailingSizePx, 0.01f)

        // Physical hinge wider than minHingeGapPx is preserved verbatim.
        val physicalHinge =
            computeHingeSplitGeometry(
                containerOriginPx = 0f,
                containerSizePx = 1800f,
                hingeStartPx = 860f,
                hingeEndPx = 940f,
                minHingeGapPx = 48f,
                minPaneSizePx = 200f,
            )
        assertNotNull(physicalHinge)
        assertEquals(860f, physicalHinge!!.leadingSizePx, 0.01f)
        assertEquals(80f, physicalHinge.hingeGapPx, 0.01f)
        assertEquals(860f, physicalHinge.trailingSizePx, 0.01f)

        // Hinge outside container bounds yields null so caller falls back gracefully.
        val outOfBounds =
            computeHingeSplitGeometry(
                containerOriginPx = 0f,
                containerSizePx = 1000f,
                hingeStartPx = 1200f,
                hingeEndPx = 1220f,
                minHingeGapPx = 48f,
                minPaneSizePx = 200f,
            )
        assertNull(outOfBounds)

        // Book posture enforces BOOK_MIN_PANE_WIDTH_DP so a crowded leading pane falls back.
        val crowdedBook =
            computeHingeSplitGeometry(
                containerOriginPx = 160f,
                containerSizePx = 560f,
                hingeStartPx = 350f,
                hingeEndPx = 370f,
                minHingeGapPx = COMPACT_MIN_CREASE_GAP_DP,
                minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP,
            )
        assertNull(crowdedBook)

        // Full-width 720dp book posture with origin at 0px splits cleanly into two 350px panes.
        val usableBook =
            computeHingeSplitGeometry(
                containerOriginPx = 0f,
                containerSizePx = 720f,
                hingeStartPx = 350f,
                hingeEndPx = 370f,
                minHingeGapPx = DEFAULT_MIN_CREASE_GAP_DP,
                minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP,
            )
        assertNotNull(usableBook)
        assertEquals(350f, usableBook!!.leadingSizePx, 0.01f)
        assertEquals(20f, usableBook.hingeGapPx, 0.01f)
        assertEquals(350f, usableBook.trailingSizePx, 0.01f)
    }

    @Test
    fun canUseInternalTwoPaneSplit_blocksWhenHostSplitActiveAndDelegatesOtherwise() {
        val tabletLayout = classifyWindowLayout(widthDp = 1280f, heightDp = 800f)
        val compactHeightLayout = classifyWindowLayout(widthDp = 844f, heightDp = 384f)
        val activeHostSelection = NonWorldSplitSelectionState().apply {
            isSplitDetailPaneActive = true
        }
        val persistentSidePaneOnlySelection = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
            isSplitDetailPaneActive = false
        }
        val collapsedHostSelection = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = false
            isSplitDetailPaneActive = false
        }

        // Active NonWorldSplitHost suppresses internal two-pane splits even at >= 600dp container width.
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(640.dp, activeHostSelection))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(1200.dp, activeHostSelection))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(599.dp, activeHostSelection))

        // PersistentRadarMapPane (isSplitSecondaryPaneVisible = true, isSplitDetailPaneActive = false)
        // also suppresses internal two-pane splits and OfflineBuildStudioScreen splits.
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(640.dp, persistentSidePaneOnlySelection))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(1200.dp, persistentSidePaneOnlySelection))
        assertEquals(
            SplitCockpitMode.NONE,
            resolveOfflineBuildStudioSplitMode(
                maxWidthDp = 720f,
                posture = WindowPostureState.FLAT,
                windowLayoutClass = tabletLayout,
                splitSelection = persistentSidePaneOnlySelection,
            ),
        )
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveOfflineBuildStudioSplitMode(
                maxWidthDp = 720f,
                posture = WindowPostureState.FLAT,
                windowLayoutClass = tabletLayout,
                splitSelection = collapsedHostSelection,
            ),
        )

        // Collapsed host side pane or standalone (null) delegates to supportsTwoPaneForContainer.
        assertTrue(tabletLayout.canUseInternalTwoPaneSplit(600.dp, collapsedHostSelection))
        assertTrue(tabletLayout.canUseInternalTwoPaneSplit(1100.dp, collapsedHostSelection))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(599.dp, collapsedHostSelection))
        assertTrue(tabletLayout.canUseInternalTwoPaneSplit(600.dp, null))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(599.dp, null))

        // Hosting inside AdaptiveSplitCockpitPane (inSplitCockpitPane = true) always suppresses
        // internal two-pane splits even when containerWidthDp >= 600.dp and splitSelection is null.
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(600.dp, null, inSplitCockpitPane = true))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(840.dp, null, inSplitCockpitPane = true))
        assertFalse(tabletLayout.canUseInternalTwoPaneSplit(1200.dp, collapsedHostSelection, inSplitCockpitPane = true))
        assertEquals(
            SplitCockpitMode.NONE,
            resolveOfflineBuildStudioSplitMode(
                maxWidthDp = 840f,
                posture = WindowPostureState.FLAT,
                windowLayoutClass = tabletLayout,
                splitSelection = null,
                inSplitCockpitPane = true,
            ),
        )

        // Compact-height landscape phone guard remains enforced regardless of host state.
        assertFalse(compactHeightLayout.canUseInternalTwoPaneSplit(640.dp, activeHostSelection))
        assertFalse(compactHeightLayout.canUseInternalTwoPaneSplit(640.dp, collapsedHostSelection))
        assertFalse(compactHeightLayout.canUseInternalTwoPaneSplit(640.dp, null))

        // Separating BOOK posture always blocks non-hinge-aware internal two-pane splits,
        // even when the host side pane is collapsed or absent and container width is >= 600dp.
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
        )
        val bookLayout = classifyWindowLayout(widthDp = 840f, heightDp = 900f, posture = bookPosture)
        assertFalse(bookLayout.canUseInternalTwoPaneSplit(600.dp, collapsedHostSelection))
        assertFalse(bookLayout.canUseInternalTwoPaneSplit(840.dp, collapsedHostSelection))
        assertFalse(bookLayout.canUseInternalTwoPaneSplit(600.dp, null))
        assertFalse(bookLayout.canUseInternalTwoPaneSplit(840.dp, null))
        assertFalse(bookLayout.canUseInternalTwoPaneSplit(840.dp, activeHostSelection))
        // OfflineBuildStudioScreen handles posture.isBook before canUseInternalTwoPaneSplit,
        // so its hinge-aligned BOOK split stays intact.
        assertEquals(
            SplitCockpitMode.BOOK,
            resolveOfflineBuildStudioSplitMode(
                maxWidthDp = 840f,
                posture = bookPosture,
                windowLayoutClass = bookLayout,
                splitSelection = collapsedHostSelection,
            ),
        )

        // Separating TABLETOP posture also blocks non-hinge-aware internal two-pane splits,
        // regardless of isSplitSecondaryPaneVisible or container width.
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 500, right = 1000, bottom = 520),
            isSeparating = true,
        )
        val tabletopLayout = classifyWindowLayout(widthDp = 1000f, heightDp = 1020f, posture = tabletopPosture)
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(600.dp, collapsedHostSelection))
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(840.dp, collapsedHostSelection))
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(1000.dp, collapsedHostSelection))
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(600.dp, null))
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(1000.dp, null))
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(840.dp, activeHostSelection))
        assertFalse(tabletopLayout.canUseInternalTwoPaneSplit(840.dp, persistentSidePaneOnlySelection))
        assertEquals(
            SplitCockpitMode.TABLETOP,
            resolveOfflineBuildStudioSplitMode(
                maxWidthDp = 1000f,
                posture = tabletopPosture,
                windowLayoutClass = tabletopLayout,
                splitSelection = collapsedHostSelection,
            ),
        )
    }

    @Test
    fun rootAndCockpitWireWindowManagerPostureObserverAndMovableWorldViewport() {
        val postureSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(postureSrc.contains("WindowInfoTracker"))
        assertTrue(postureSrc.contains("windowLayoutInfo(activity)"))
        assertTrue(postureSrc.contains("LocalWindowPosture"))

        val scaffoldSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(scaffoldSrc.contains("SplitCockpitMode.TABLETOP"))
        assertTrue(scaffoldSrc.contains("SplitCockpitMode.BOOK"))
        assertTrue(scaffoldSrc.contains("posture_hinge_spacer"))

        val rootSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(rootSrc.contains("LocalWindowPosture provides windowPosture"))
        assertTrue(rootSrc.contains("resolveSplitCockpitMode("))
        assertTrue(rootSrc.contains("FoldableTwoPaneScaffold("))
        assertTrue(rootSrc.contains("R.string.shell_root_open_bottom_cockpit"))

        val cockpitSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(cockpitSrc.contains("LocalWindowPosture.current"))
        assertTrue(cockpitSrc.contains("R.string.shell_root_collapse_bottom_cockpit"))
        assertTrue(cockpitSrc.contains("R.string.shell_root_collapse_side_cockpit"))
    }

    @Test
    fun resolveTabletopPaneHeightsDp_computesCompactHeightsFor600x800HingeAndFallbackWeights() {
        val centeredHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )
        val hingeSplit = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
        )
        assertEquals(390f, hingeSplit.primaryHeightDp, 0.01f)
        assertEquals(390f, hingeSplit.secondaryHeightDp, 0.01f)
        assertTrue(classifyWindowLayout(600f, hingeSplit.primaryHeightDp, centeredHinge).isCompactHeight)
        assertTrue(classifyWindowLayout(600f, hingeSplit.secondaryHeightDp, centeredHinge).isCompactHeight)

        // With a 56dp top bar container origin, primary shrinks while secondary stays below hinge.
        val offsetSplit = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYDp = 56f,
        )
        assertEquals(334f, offsetSplit.primaryHeightDp, 0.01f)
        assertEquals(390f, offsetSplit.secondaryHeightDp, 0.01f)

        // Swapped panes assign bottom height to primary and top height to secondary.
        val swappedSplit = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYDp = 56f,
            swapPanesInTabletop = true,
        )
        assertEquals(390f, swappedSplit.primaryHeightDp, 0.01f)
        assertEquals(334f, swappedSplit.secondaryHeightDp, 0.01f)

        // Fallback weighted split when hinge bounds are absent.
        val noHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = null,
            isSeparating = true,
        )
        val fallbackSplit = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = noHinge,
            density = 1f,
            primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
            secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
        )
        val expectedAvailable = 800f - DEFAULT_MIN_CREASE_GAP_DP
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_PRIMARY_WEIGHT, fallbackSplit.primaryHeightDp, 0.01f)
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_SECONDARY_WEIGHT, fallbackSplit.secondaryHeightDp, 0.01f)
        assertTrue(classifyWindowLayout(600f, fallbackSplit.primaryHeightDp, noHinge).isCompactHeight)
        assertTrue(classifyWindowLayout(600f, fallbackSplit.secondaryHeightDp, noHinge).isCompactHeight)

        // Tall tabletop panes >= 480dp remain non-compact.
        val tallHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 540, right = 600, bottom = 560),
            isSeparating = true,
        )
        val tallSplit = resolveTabletopPaneHeightsDp(
            windowHeightDp = 1100f,
            posture = tallHinge,
            density = 1f,
        )
        assertEquals(540f, tallSplit.primaryHeightDp, 0.01f)
        assertEquals(540f, tallSplit.secondaryHeightDp, 0.01f)
        assertFalse(classifyWindowLayout(600f, tallSplit.primaryHeightDp, tallHinge).isCompactHeight)
        assertFalse(classifyWindowLayout(600f, tallSplit.secondaryHeightDp, tallHinge).isCompactHeight)
    }

    @Test
    fun splitCockpitMode_isDockedSplitCockpit_excludesNoneAndDesktopFloaters() {
        assertFalse(SplitCockpitMode.NONE.isDockedSplitCockpit)
        assertFalse(SplitCockpitMode.DESKTOP_FLOATERS.isDockedSplitCockpit)
        assertTrue(SplitCockpitMode.WIDE_HORIZONTAL.isDockedSplitCockpit)
        assertTrue(SplitCockpitMode.PORTRAIT_STACKED.isDockedSplitCockpit)
        assertTrue(SplitCockpitMode.TABLETOP.isDockedSplitCockpit)
        assertTrue(SplitCockpitMode.BOOK.isDockedSplitCockpit)

        val desktopMode = resolveSplitCockpitMode(
            availWidthDp = 1440f,
            posture = WindowPostureState.FLAT,
            availHeightDp = 900f,
            desktopFloatersEnabled = true,
        )
        assertEquals(SplitCockpitMode.DESKTOP_FLOATERS, desktopMode)
        assertFalse(desktopMode.isDockedSplitCockpit)

        val wideHorizontalMode = resolveSplitCockpitMode(
            availWidthDp = 1280f,
            posture = WindowPostureState.FLAT,
            availHeightDp = 800f,
            desktopFloatersEnabled = true,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, wideHorizontalMode)
        assertTrue(wideHorizontalMode.isDockedSplitCockpit)
    }

    @Test
    fun resolvePortraitStackedPaneHeightsDp_computesWeightedStructuralHeights() {
        val stacked = resolvePortraitStackedPaneHeightsDp(
            windowHeightDp = 1024f,
            primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
            secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
        )
        val expectedAvailable = 1024f - 1f
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_PRIMARY_WEIGHT, stacked.primaryHeightDp, 0.01f)
        assertEquals(expectedAvailable * NON_WORLD_SPLIT_SECONDARY_WEIGHT, stacked.secondaryHeightDp, 0.01f)
        assertFalse(classifyWindowLayout(768f, stacked.primaryHeightDp).isCompactHeight)
        assertTrue(classifyWindowLayout(768f, stacked.secondaryHeightDp).isCompactHeight)

        // With a top bar offset, both panes shrink proportionally from the structural container height.
        val offsetStacked = resolvePortraitStackedPaneHeightsDp(
            windowHeightDp = 900f,
            containerOriginInWindowYDp = 64f,
            primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
            secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
        )
        val expectedOffsetAvailable = 900f - 64f - 1f
        assertEquals(expectedOffsetAvailable * NON_WORLD_SPLIT_PRIMARY_WEIGHT, offsetStacked.primaryHeightDp, 0.01f)
        assertEquals(expectedOffsetAvailable * NON_WORLD_SPLIT_SECONDARY_WEIGHT, offsetStacked.secondaryHeightDp, 0.01f)
        assertTrue(classifyWindowLayout(768f, offsetStacked.primaryHeightDp).isCompactHeight)
        assertTrue(classifyWindowLayout(768f, offsetStacked.secondaryHeightDp).isCompactHeight)

        // Subtracting bottomChromeHeightDp (e.g. 49dp toggle bar) shrinks available height accordingly.
        val withBottomChrome = resolvePortraitStackedPaneHeightsDp(
            windowHeightDp = 900f,
            containerOriginInWindowYDp = 64f,
            primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
            secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
            bottomChromeHeightDp = TRAILING_TABLETOP_BAR_HEIGHT_DP,
        )
        val expectedBottomChromeAvailable = 900f - 64f - TRAILING_TABLETOP_BAR_HEIGHT_DP - 1f
        assertEquals(
            expectedBottomChromeAvailable * NON_WORLD_SPLIT_PRIMARY_WEIGHT,
            withBottomChrome.primaryHeightDp,
            0.01f,
        )
        assertEquals(
            expectedBottomChromeAvailable * NON_WORLD_SPLIT_SECONDARY_WEIGHT,
            withBottomChrome.secondaryHeightDp,
            0.01f,
        )

        // Excessive bottomChromeHeightDp clamps negative available height to zero.
        val clampedToZero = resolvePortraitStackedPaneHeightsDp(
            windowHeightDp = 400f,
            containerOriginInWindowYDp = 100f,
            primaryWeight = NON_WORLD_SPLIT_PRIMARY_WEIGHT,
            secondaryWeight = NON_WORLD_SPLIT_SECONDARY_WEIGHT,
            bottomChromeHeightDp = 500f,
        )
        assertEquals(0f, clampedToZero.primaryHeightDp, 0.01f)
        assertEquals(0f, clampedToZero.secondaryHeightDp, 0.01f)

        // Negative bottomChromeHeightDp is clamped to zero.
        val negativeBottomChrome = resolvePortraitStackedPaneHeightsDp(
            windowHeightDp = 900f,
            containerOriginInWindowYDp = 0f,
            primaryWeight = 0.5f,
            secondaryWeight = 0.5f,
            bottomChromeHeightDp = -40f,
        )
        assertEquals((900f - 1f) * 0.5f, negativeBottomChrome.primaryHeightDp, 0.01f)
        assertEquals((900f - 1f) * 0.5f, negativeBottomChrome.secondaryHeightDp, 0.01f)
    }

    @Test
    fun resolveRootPostRailSplitState_unifiesWorldAndNonWorldModesFromPostRailWidth() {
        val portrait840 = classifyLinkpointWindowClass(widthDp = 840f, heightDp = 1280f)
        val portraitState = resolveRootPostRailSplitState(
            windowClass = portrait840,
            containerWidthDp = 760f,
            desktopFloatersEnabled = false,
        )
        assertEquals(760f, portraitState.containerWidthDp, 0.01f)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, portraitState.worldSplitMode)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, portraitState.nonWorldSplitMode)

        val square840 = classifyLinkpointWindowClass(widthDp = 840f, heightDp = 840f)
        val square840StandardRail = resolveRootPostRailSplitState(
            windowClass = square840,
            containerWidthDp = 732f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, square840StandardRail.worldSplitMode)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, square840StandardRail.nonWorldSplitMode)

        val square840MetroRail = resolveRootPostRailSplitState(
            windowClass = square840,
            containerWidthDp = 680f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, square840MetroRail.worldSplitMode)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, square840MetroRail.nonWorldSplitMode)

        val landscape919 = classifyLinkpointWindowClass(widthDp = 919f, heightDp = 720f)
        val landscape919MetroRail = resolveRootPostRailSplitState(
            windowClass = landscape919,
            containerWidthDp = 759f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, landscape919MetroRail.worldSplitMode)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, landscape919MetroRail.nonWorldSplitMode)

        val landscape920 = classifyLinkpointWindowClass(widthDp = 920f, heightDp = 600f)
        val landscape920State = resolveRootPostRailSplitState(
            windowClass = landscape920,
            containerWidthDp = 760f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, landscape920State.worldSplitMode)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, landscape920State.nonWorldSplitMode)

        val sub600PostRailState = resolveRootPostRailSplitState(
            windowClass = landscape920,
            containerWidthDp = 599f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.NONE, sub600PostRailState.worldSplitMode)
        assertEquals(SplitCockpitMode.NONE, sub600PostRailState.nonWorldSplitMode)

        val landscape1024 = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 768f)
        val landscape1024State = resolveRootPostRailSplitState(
            windowClass = landscape1024,
            containerWidthDp = 864f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, landscape1024State.worldSplitMode)
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, landscape1024State.nonWorldSplitMode)
    }

    @Test
    fun resolveShellRootPostRailSplitState_preservesPostRailWidthAcrossFontScaleLargeTypeDesktopFloatersAndImeHeight() {
        // Body measures 760dp post-rail width on an 840x1280 portrait tablet (80dp wide rail).
        val baselinePortrait = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
            fontScale = 1.0f,
            largeTypeEnabled = false,
            desktopFloatersEnabled = false,
        )
        val measuredBodyState = resolveRootPostRailSplitState(
            windowClass = baselinePortrait,
            containerWidthDp = 760f,
            desktopFloatersEnabled = false,
        )
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, measuredBodyState.worldSplitMode)

        // Custom font scale (1.2f) keeps the measured 760dp post-rail width and PORTRAIT_STACKED mode.
        val fontScaledPortrait = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
            fontScale = 1.2f,
            largeTypeEnabled = false,
        )
        assertTrue(hasMatchingPostRailGeometry(measuredBodyState.windowClass, fontScaledPortrait))
        val fontScaledShellState = resolveShellRootPostRailSplitState(
            windowClass = fontScaledPortrait,
            activePostRailSplitState = measuredBodyState,
            desktopFloatersEnabled = false,
        )
        assertEquals(760f, fontScaledShellState.containerWidthDp, 0.01f)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, fontScaledShellState.worldSplitMode)
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = fontScaledShellState.worldSplitMode,
                viewportWidthDp = 840.dp,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
            ),
        )

        // Large Type enabled (changes effectiveFontScale and collapseHeaderActions) keeps 760dp post-rail width.
        val largeTypePortrait = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
            fontScale = 1.0f,
            largeTypeEnabled = true,
        )
        assertTrue(largeTypePortrait.collapseHeaderActions)
        assertTrue(hasMatchingPostRailGeometry(measuredBodyState.windowClass, largeTypePortrait))
        val largeTypeShellState = resolveShellRootPostRailSplitState(
            windowClass = largeTypePortrait,
            activePostRailSplitState = measuredBodyState,
            desktopFloatersEnabled = false,
        )
        assertEquals(760f, largeTypeShellState.containerWidthDp, 0.01f)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, largeTypeShellState.worldSplitMode)
        assertEquals(
            ORBITAL_WIDE_CANOPY_MAX_WIDTH,
            resolveOrbitalWideCanopyMaxWidth(
                splitMode = largeTypeShellState.worldSplitMode,
                viewportWidthDp = 840.dp,
                startInset = 80.dp,
                horizontalPadding = 16.dp,
            ),
        )

        // Vertical IME height reduction without width/orientation change retains measured 760dp post-rail width.
        val imeShrunkPortrait = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 960f,
            posture = WindowPostureState.FLAT,
            fontScale = 1.2f,
            largeTypeEnabled = true,
        )
        assertTrue(hasMatchingPostRailGeometry(measuredBodyState.windowClass, imeShrunkPortrait))
        val imeShellState = resolveShellRootPostRailSplitState(
            windowClass = imeShrunkPortrait,
            activePostRailSplitState = measuredBodyState,
            desktopFloatersEnabled = false,
        )
        assertEquals(760f, imeShellState.containerWidthDp, 0.01f)
        assertEquals(SplitCockpitMode.PORTRAIT_STACKED, imeShellState.worldSplitMode)

        // 1440dp desktop-class viewport with desktopFloatersEnabled = true preserves post-rail width
        // even when windowClass.splitMode differs from desktopFloatersEnabled-derived splitMode.
        val desktopBodyWindowClass = classifyLinkpointWindowClass(
            widthDp = 1440f,
            heightDp = 900f,
            posture = WindowPostureState.FLAT,
            fontScale = 1.2f,
            largeTypeEnabled = true,
            desktopFloatersEnabled = false,
        )
        val desktopBodyState = resolveRootPostRailSplitState(
            windowClass = desktopBodyWindowClass,
            containerWidthDp = 1360f,
            desktopFloatersEnabled = true,
        )
        val desktopShellWindowClass = classifyLinkpointWindowClass(
            widthDp = 1440f,
            heightDp = 900f,
            posture = WindowPostureState.FLAT,
            fontScale = 1.0f,
            largeTypeEnabled = false,
            desktopFloatersEnabled = true,
        )
        assertTrue(hasMatchingPostRailGeometry(desktopBodyState.windowClass, desktopShellWindowClass))
        val desktopShellState = resolveShellRootPostRailSplitState(
            windowClass = desktopShellWindowClass,
            activePostRailSplitState = desktopBodyState,
            desktopFloatersEnabled = true,
        )
        assertEquals(1360f, desktopShellState.containerWidthDp, 0.01f)
        assertEquals(SplitCockpitMode.DESKTOP_FLOATERS, desktopBodyState.worldSplitMode)
        assertEquals(SplitCockpitMode.DESKTOP_FLOATERS, desktopShellState.worldSplitMode)
    }

    @Test
    fun resolveShellRootPostRailSplitState_fallsBackToCanonicalWidthOnResizeRotationOrPostureChange() {
        val portrait840 = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
        )
        val measuredPortraitState = resolveRootPostRailSplitState(
            windowClass = portrait840,
            containerWidthDp = 760f,
            desktopFloatersEnabled = false,
        )

        // Horizontal resize invalidates stale 760dp post-rail measurement.
        val resized1024 = classifyLinkpointWindowClass(
            widthDp = 1024f,
            heightDp = 1280f,
            posture = WindowPostureState.FLAT,
        )
        assertFalse(hasMatchingPostRailGeometry(measuredPortraitState.windowClass, resized1024))
        assertEquals(
            1024f,
            resolveEffectiveShellPostRailWidthDp(resized1024, measuredPortraitState),
            0.01f,
        )
        assertEquals(
            SplitCockpitMode.WIDE_HORIZONTAL,
            resolveShellRootPostRailSplitState(resized1024, measuredPortraitState).worldSplitMode,
        )

        // Rotation (orientation change) invalidates stale post-rail measurement even at same width.
        val rotatedLandscapeSameWidth = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 600f,
            posture = WindowPostureState.FLAT,
        )
        assertFalse(hasMatchingPostRailGeometry(measuredPortraitState.windowClass, rotatedLandscapeSameWidth))
        assertEquals(
            840f,
            resolveEffectiveShellPostRailWidthDp(rotatedLandscapeSameWidth, measuredPortraitState),
            0.01f,
        )

        val rotatedLandscape1280 = classifyLinkpointWindowClass(
            widthDp = 1280f,
            heightDp = 840f,
            posture = WindowPostureState.FLAT,
        )
        assertFalse(hasMatchingPostRailGeometry(measuredPortraitState.windowClass, rotatedLandscape1280))
        assertEquals(
            1280f,
            resolveEffectiveShellPostRailWidthDp(rotatedLandscape1280, measuredPortraitState),
            0.01f,
        )

        // Foldable posture change (FLAT -> BOOK / TABLETOP) invalidates stale measurement.
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            hingeBoundsPx = HingeBoundsPx(left = 416, top = 0, right = 424, bottom = 1280),
        )
        val book840 = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = bookPosture,
        )
        assertFalse(hasMatchingPostRailGeometry(measuredPortraitState.windowClass, book840))
        assertEquals(840f, resolveEffectiveShellPostRailWidthDp(book840, measuredPortraitState), 0.01f)
        assertEquals(
            SplitCockpitMode.BOOK,
            resolveShellRootPostRailSplitState(book840, measuredPortraitState).worldSplitMode,
        )

        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            isSeparating = true,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 636, right = 840, bottom = 644),
        )
        val tabletop840 = classifyLinkpointWindowClass(
            widthDp = 840f,
            heightDp = 1280f,
            posture = tabletopPosture,
        )
        assertFalse(hasMatchingPostRailGeometry(measuredPortraitState.windowClass, tabletop840))
        assertEquals(840f, resolveEffectiveShellPostRailWidthDp(tabletop840, measuredPortraitState), 0.01f)
        assertEquals(
            SplitCockpitMode.TABLETOP,
            resolveShellRootPostRailSplitState(tabletop840, measuredPortraitState).worldSplitMode,
        )
    }

    @Test
    fun resolveNonWorldSplitWeights_rebalancesPortraitStackedWhenImeIsActive() {
        val normalPortrait = resolveNonWorldSplitWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = false,
            primaryFocused = false,
            secondaryFocused = true,
        )
        assertEquals(NON_WORLD_SPLIT_PRIMARY_WEIGHT, normalPortrait.primaryWeight, 0.001f)
        assertEquals(NON_WORLD_SPLIT_SECONDARY_WEIGHT, normalPortrait.secondaryWeight, 0.001f)

        val secondaryFocusedIme = resolveNonWorldSplitWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = true,
            primaryFocused = false,
            secondaryFocused = true,
        )
        assertTrue(secondaryFocusedIme.secondaryWeight >= 0.62f)
        assertEquals(1f, secondaryFocusedIme.primaryWeight + secondaryFocusedIme.secondaryWeight, 0.001f)

        val primaryFocusedIme = resolveNonWorldSplitWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = true,
            primaryFocused = true,
            secondaryFocused = false,
        )
        assertTrue(primaryFocusedIme.primaryWeight >= 0.62f)
        assertEquals(1f, primaryFocusedIme.primaryWeight + primaryFocusedIme.secondaryWeight, 0.001f)

        // WIDE_HORIZONTAL is unaffected by IME.
        val wideHorizontalIme = resolveNonWorldSplitWeights(
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            imeVisible = true,
            primaryFocused = false,
            secondaryFocused = true,
        )
        assertEquals(NON_WORLD_SPLIT_PRIMARY_WEIGHT, wideHorizontalIme.primaryWeight, 0.001f)
        assertEquals(NON_WORLD_SPLIT_SECONDARY_WEIGHT, wideHorizontalIme.secondaryWeight, 0.001f)
    }

    @Test
    fun resolveSplitPaneWeights_unifiesPortraitStackedImeRebalanceAcrossSplitHosts() {
        val portraitNoIme = resolveSplitPaneWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = false,
            primaryFocused = false,
            secondaryFocused = false,
        )
        assertEquals(0.56f, portraitNoIme.primaryWeight, 0.001f)
        assertEquals(0.44f, portraitNoIme.secondaryWeight, 0.001f)

        val portraitImeDefault = resolveSplitPaneWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = true,
            primaryFocused = false,
            secondaryFocused = false,
        )
        assertEquals(0.36f, portraitImeDefault.primaryWeight, 0.001f)
        assertEquals(0.64f, portraitImeDefault.secondaryWeight, 0.001f)

        val portraitImeDockedFocused = resolveSplitPaneWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = true,
            primaryFocused = false,
            secondaryFocused = true,
        )
        assertEquals(0.36f, portraitImeDockedFocused.primaryWeight, 0.001f)
        assertEquals(0.64f, portraitImeDockedFocused.secondaryWeight, 0.001f)

        val portraitImePrimaryFocused = resolveSplitPaneWeights(
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            imeVisible = true,
            primaryFocused = true,
            secondaryFocused = false,
        )
        assertEquals(0.64f, portraitImePrimaryFocused.primaryWeight, 0.001f)
        assertEquals(0.36f, portraitImePrimaryFocused.secondaryWeight, 0.001f)

        for (mode in listOf(SplitCockpitMode.WIDE_HORIZONTAL, SplitCockpitMode.BOOK, SplitCockpitMode.TABLETOP)) {
            val weights = resolveSplitPaneWeights(
                splitMode = mode,
                imeVisible = true,
                primaryFocused = false,
                secondaryFocused = true,
            )
            assertEquals("Expected $mode to keep 0.56f primary weight", 0.56f, weights.primaryWeight, 0.001f)
            assertEquals("Expected $mode to keep 0.44f secondary weight", 0.44f, weights.secondaryWeight, 0.001f)
        }
    }

    @Test
    fun resolveCollapsedVerticalSplitExpandHudBottomClearanceDp_clearsOnlyCollapsedVerticalSplitModes() {
        val portraitClearance = resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
            isZen = false,
            canSplit = true,
            splitCockpitEnabled = false,
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            menuItemVerticalPadding = 6.dp,
        )
        assertEquals(58.dp, portraitClearance)

        val tabletopMeasuredClearance = resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
            isZen = false,
            canSplit = true,
            splitCockpitEnabled = false,
            splitMode = SplitCockpitMode.TABLETOP,
            menuItemVerticalPadding = 6.dp,
            measuredExpandChipHeight = 56.dp,
        )
        assertEquals(66.dp, tabletopMeasuredClearance)

        assertEquals(
            0.dp,
            resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                isZen = true,
                canSplit = true,
                splitCockpitEnabled = false,
                splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                menuItemVerticalPadding = 6.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                isZen = false,
                canSplit = true,
                splitCockpitEnabled = true,
                splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                menuItemVerticalPadding = 6.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                isZen = false,
                canSplit = true,
                splitCockpitEnabled = false,
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                menuItemVerticalPadding = 6.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveCollapsedVerticalSplitExpandHudBottomClearanceDp(
                isZen = false,
                canSplit = true,
                splitCockpitEnabled = false,
                splitMode = SplitCockpitMode.BOOK,
                menuItemVerticalPadding = 6.dp,
            ),
        )
    }

    @Test
    fun resolveForLayoutDirection_mapsPhysicalSpansToLogicalStartAndEndForLtrAndRtl() {
        // Symmetric container: both LTR and RTL map to equal start/end spans.
        val symmetric = computeHingeSplitGeometry(
            containerOriginPx = 0f,
            containerSizePx = 840f,
            hingeStartPx = 416f,
            hingeEndPx = 424f,
            minHingeGapPx = COMPACT_MIN_CREASE_GAP_DP,
            minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP,
        )
        assertNotNull(symmetric)
        val symmetricLtr = symmetric!!.resolveForLayoutDirection(LayoutDirection.Ltr)
        val symmetricRtl = symmetric.resolveForLayoutDirection(LayoutDirection.Rtl)
        assertEquals(416f, symmetricLtr.startSizePx, 0.01f)
        assertEquals(8f, symmetricLtr.hingeGapPx, 0.01f)
        assertEquals(416f, symmetricLtr.endSizePx, 0.01f)
        assertEquals(416f, symmetricRtl.startSizePx, 0.01f)
        assertEquals(8f, symmetricRtl.hingeGapPx, 0.01f)
        assertEquals(416f, symmetricRtl.endSizePx, 0.01f)

        // Off-center vertical hinge: LTR start is physical left (280), RTL start is physical right (540).
        val offCenter = computeHingeSplitGeometry(
            containerOriginPx = 0f,
            containerSizePx = 840f,
            hingeStartPx = 280f,
            hingeEndPx = 300f,
            minHingeGapPx = COMPACT_MIN_CREASE_GAP_DP,
            minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP,
        )
        assertNotNull(offCenter)
        val offCenterLtr = offCenter!!.resolveForLayoutDirection(LayoutDirection.Ltr)
        val offCenterRtl = offCenter.resolveForLayoutDirection(LayoutDirection.Rtl)
        assertEquals(280f, offCenterLtr.startSizePx, 0.01f)
        assertEquals(20f, offCenterLtr.hingeGapPx, 0.01f)
        assertEquals(540f, offCenterLtr.endSizePx, 0.01f)
        assertEquals(540f, offCenterRtl.startSizePx, 0.01f)
        assertEquals(20f, offCenterRtl.hingeGapPx, 0.01f)
        assertEquals(280f, offCenterRtl.endSizePx, 0.01f)

        // 840dp book foldable with 80dp start rail in RTL (container [0, 760], hinge [416, 424]):
        // physical left is 416px, physical right is 336px -> RTL start is 336px, end is 416px.
        val rtlRailOffset = computeHingeSplitGeometry(
            containerOriginPx = 0f,
            containerSizePx = 760f,
            hingeStartPx = 416f,
            hingeEndPx = 424f,
            minHingeGapPx = COMPACT_MIN_CREASE_GAP_DP,
            minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP,
        )
        assertNotNull(rtlRailOffset)
        val rtlRailResolved = rtlRailOffset!!.resolveForLayoutDirection(LayoutDirection.Rtl)
        assertEquals(336f, rtlRailResolved.startSizePx, 0.01f)
        assertEquals(8f, rtlRailResolved.hingeGapPx, 0.01f)
        assertEquals(416f, rtlRailResolved.endSizePx, 0.01f)

        // 840dp book foldable with 80dp start rail in LTR (container [80, 840], hinge [416, 424]):
        // physical left is 336px, physical right is 416px -> LTR start is 336px, end is 416px.
        val ltrRailOffset = computeHingeSplitGeometry(
            containerOriginPx = 80f,
            containerSizePx = 760f,
            hingeStartPx = 416f,
            hingeEndPx = 424f,
            minHingeGapPx = COMPACT_MIN_CREASE_GAP_DP,
            minPaneSizePx = BOOK_MIN_PANE_WIDTH_DP,
        )
        assertNotNull(ltrRailOffset)
        val ltrRailResolved = ltrRailOffset!!.resolveForLayoutDirection(LayoutDirection.Ltr)
        assertEquals(336f, ltrRailResolved.startSizePx, 0.01f)
        assertEquals(8f, ltrRailResolved.hingeGapPx, 0.01f)
        assertEquals(416f, ltrRailResolved.endSizePx, 0.01f)
    }

    @Test
    fun resolveTabletopPaneHeightsDp_subtractsStaticBottomChromeWithoutAffectingTopPane() {
        val centeredHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        // Default bottomChromeHeightDp = 0f preserves existing heights.
        val baseline = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
        )
        assertEquals(390f, baseline.primaryHeightDp, 0.01f)
        assertEquals(390f, baseline.secondaryHeightDp, 0.01f)

        // Narrow < 720dp tabletop with 80dp static bottom navigation bar reduces lower pane height only.
        val withBottomBar = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            bottomChromeHeightDp = 80f,
        )
        assertEquals(390f, withBottomBar.primaryHeightDp, 0.01f)
        assertEquals(310f, withBottomBar.secondaryHeightDp, 0.01f)

        // Combined top bar origin (56dp) and bottom chrome (80dp) shrink top and bottom panes independently.
        val withTopAndBottomChrome = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYDp = 56f,
            bottomChromeHeightDp = 80f,
        )
        assertEquals(334f, withTopAndBottomChrome.primaryHeightDp, 0.01f)
        assertEquals(310f, withTopAndBottomChrome.secondaryHeightDp, 0.01f)

        // Swapped panes assign the reduced lower pane height to primaryHeightDp.
        val swappedWithBottomBar = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            bottomChromeHeightDp = 80f,
            swapPanesInTabletop = true,
        )
        assertEquals(310f, swappedWithBottomBar.primaryHeightDp, 0.01f)
        assertEquals(390f, swappedWithBottomBar.secondaryHeightDp, 0.01f)

        // Fallback weighted split (null hinge bounds) excludes bottom chrome from available height.
        val noHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = null,
            isSeparating = true,
        )
        val fallbackWithBottomBar = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = noHinge,
            density = 1f,
            primaryWeight = 0.5f,
            secondaryWeight = 0.5f,
            bottomChromeHeightDp = 80f,
        )
        val expectedAvailable = 800f - 80f - DEFAULT_MIN_CREASE_GAP_DP
        assertEquals(expectedAvailable * 0.5f, fallbackWithBottomBar.primaryHeightDp, 0.01f)
        assertEquals(expectedAvailable * 0.5f, fallbackWithBottomBar.secondaryHeightDp, 0.01f)

        // Non-finite, negative, or oversized bottomChromeHeightDp values are safely clamped.
        val nanBottomChrome = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            bottomChromeHeightDp = Float.NaN,
        )
        assertEquals(390f, nanBottomChrome.primaryHeightDp, 0.01f)
        assertEquals(390f, nanBottomChrome.secondaryHeightDp, 0.01f)

        val negativeBottomChrome = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            bottomChromeHeightDp = -40f,
        )
        assertEquals(390f, negativeBottomChrome.primaryHeightDp, 0.01f)
        assertEquals(390f, negativeBottomChrome.secondaryHeightDp, 0.01f)

        val oversizedBottomChrome = resolveTabletopPaneHeightsDp(
            windowHeightDp = 800f,
            posture = centeredHinge,
            density = 1f,
            bottomChromeHeightDp = 1200f,
        )
        assertEquals(0f, oversizedBottomChrome.primaryHeightDp, 0.01f)
        assertEquals(0f, oversizedBottomChrome.secondaryHeightDp, 0.01f)
    }

    @Test
    fun resolveTabletopSplitLayout_usesStructuralPreImeHeightAndClampsOnlyOnExtremeShrinkage() {
        val centeredHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        // Pre-IME: structural height is 720px (800 - 80), trailing bar stays visible.
        val preIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 720f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomChromeHeightDp = 80f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        val preImeGeometry = requireNotNull(preIme.structuralGeometry)
        assertEquals(390f, preImeGeometry.leadingSizePx, 0.01f)
        assertEquals(20f, preImeGeometry.hingeGapPx, 0.01f)
        assertEquals(310f, preImeGeometry.trailingSizePx, 0.01f)
        assertEquals(390f, requireNotNull(preIme.effectiveLeadingSizePx), 0.01f)
        assertEquals(20f, preIme.effectiveHingeGapPx, 0.01f)
        assertTrue(preIme.showTrailingTabletopBar)

        // Typical IME shrinkage (720 -> 460): structural geometry stays valid, leading stays pinned
        // at 390, hinge stays 20, and trailing tabletop bar is suppressed because 50dp < 169dp.
        val imeShrunk = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 460f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomChromeHeightDp = 80f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertEquals(preImeGeometry, imeShrunk.structuralGeometry)
        assertEquals(390f, requireNotNull(imeShrunk.effectiveLeadingSizePx), 0.01f)
        assertEquals(20f, imeShrunk.effectiveHingeGapPx, 0.01f)
        assertFalse(imeShrunk.showTrailingTabletopBar)

        // Collapsed secondary keeps trailing toggle bar visible even when live height is smaller.
        val collapsedIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 460f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomChromeHeightDp = 80f,
            showSecondary = false,
            hasTrailingTabletopBar = true,
        )
        assertTrue(collapsedIme.showTrailingTabletopBar)

        // Partial hinge overlap clips the visible gap without stealing the leading pane's pixels.
        val partialIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 400f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomChromeHeightDp = 80f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertEquals(preImeGeometry, partialIme.structuralGeometry)
        assertEquals(390f, requireNotNull(partialIme.effectiveLeadingSizePx), 0.01f)
        assertEquals(10f, partialIme.effectiveHingeGapPx, 0.01f)
        assertFalse(partialIme.showTrailingTabletopBar)

        // Extreme IME shrinkage covers the hinge entirely: keep all visible leading content.
        val extremeIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 300f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomChromeHeightDp = 80f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertEquals(preImeGeometry, extremeIme.structuralGeometry)
        assertEquals(300f, requireNotNull(extremeIme.effectiveLeadingSizePx), 0.01f)
        assertEquals(0f, extremeIme.effectiveHingeGapPx, 0.01f)
        assertFalse(extremeIme.showTrailingTabletopBar)

        // Without a valid structural hinge, structuralGeometry remains null so single-pane fallback still works.
        val noHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = null,
            isSeparating = true,
        )
        val noHingeLayout = resolveTabletopSplitLayout(
            posture = noHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 460f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomChromeHeightDp = 80f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertNull(noHingeLayout.structuralGeometry)
        assertNull(noHingeLayout.effectiveLeadingSizePx)
    }

    @Test
    fun resolveBookLeadingPaneWidthDp_computesDirectionalLeadingPaneAndFallsBackCleanly() {
        val density = Density(density = 2f)
        val book640 = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(left = 624, top = 0, right = 656, bottom = 1200),
        )
        val ltr640 = resolveBookLeadingPaneWidthDp(
            posture = book640,
            viewportWidthDp = 640.dp,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtl640 = resolveBookLeadingPaneWidthDp(
            posture = book640,
            viewportWidthDp = 640.dp,
            density = density,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertNotNull(ltr640)
        assertNotNull(rtl640)
        assertEquals(312f, ltr640!!.value, 0.01f)
        assertEquals(312f, rtl640!!.value, 0.01f)

        // Asymmetric hinge on 720dp book foldable: physical left = 300dp, hinge = 16dp, physical right = 404dp.
        val asymmetric720 = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(left = 600, top = 0, right = 632, bottom = 1200),
        )
        val ltrAsym = resolveBookLeadingPaneWidthDp(
            posture = asymmetric720,
            viewportWidthDp = 720.dp,
            density = density,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtlAsym = resolveBookLeadingPaneWidthDp(
            posture = asymmetric720,
            viewportWidthDp = 720.dp,
            density = density,
            layoutDirection = LayoutDirection.Rtl,
        )
        assertEquals(300f, ltrAsym!!.value, 0.01f)
        assertEquals(404f, rtlAsym!!.value, 0.01f)

        // Non-book postures, null viewport, null hinge bounds, or out-of-bounds hinges return null.
        assertNull(
            resolveBookLeadingPaneWidthDp(
                posture = WindowPostureState.FLAT,
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
            ),
        )
        val tabletop = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            isSeparating = true,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 592, right = 1280, bottom = 608),
        )
        assertNull(
            resolveBookLeadingPaneWidthDp(
                posture = tabletop,
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
            ),
        )
        assertNull(
            resolveBookLeadingPaneWidthDp(
                posture = book640,
                viewportWidthDp = null,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
            ),
        )
        assertNull(
            resolveBookLeadingPaneWidthDp(
                posture = book640.copy(hingeBoundsPx = null),
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
            ),
        )
        assertNull(
            resolveBookLeadingPaneWidthDp(
                posture = book640.copy(hingeBoundsPx = HingeBoundsPx(left = 100, top = 0, right = 116, bottom = 1200)),
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
            ),
        )
    }

    @Test
    fun resolveFoldableSplitOverlayInsets_routesAcrossTabletopPortraitStackedBookWideAndCollapsedStates() {
        val overlay = PaddingValues(start = 16.dp, top = 24.dp, end = 8.dp, bottom = 92.dp)

        // TABLETOP expanded (default): top primary gets 0.dp bottom, lower secondary gets 92.dp bottom.
        val tabletopExpanded = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.TABLETOP,
            showSecondary = true,
            swapPanesInTabletop = false,
            hasTrailingTabletopBar = false,
        )
        assertEquals(0.dp, tabletopExpanded.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(24.dp, tabletopExpanded.primaryOverlayInsets.calculateTopPadding())
        assertEquals(0.dp, tabletopExpanded.secondaryOverlayInsets.calculateTopPadding())
        assertEquals(92.dp, tabletopExpanded.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, tabletopExpanded.trailingTabletopBarBottomPadding)

        // TABLETOP expanded + swapped: secondary is on top (0.dp bottom), primary is on bottom (92.dp bottom).
        val tabletopSwapped = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.TABLETOP,
            showSecondary = true,
            swapPanesInTabletop = true,
            hasTrailingTabletopBar = false,
        )
        assertEquals(0.dp, tabletopSwapped.primaryOverlayInsets.calculateTopPadding())
        assertEquals(92.dp, tabletopSwapped.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(24.dp, tabletopSwapped.secondaryOverlayInsets.calculateTopPadding())
        assertEquals(0.dp, tabletopSwapped.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, tabletopSwapped.trailingTabletopBarBottomPadding)

        // TABLETOP collapsed with trailing bar: primary gets 0.dp bottom, trailing bar reserves 92.dp.
        val tabletopCollapsed = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.TABLETOP,
            showSecondary = false,
            hasTrailingTabletopBar = true,
        )
        assertEquals(0.dp, tabletopCollapsed.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(24.dp, tabletopCollapsed.primaryOverlayInsets.calculateTopPadding())
        assertEquals(0.dp, tabletopCollapsed.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(92.dp, tabletopCollapsed.trailingTabletopBarBottomPadding)

        // TABLETOP expanded with trailing bar: trailing bar reserves 92.dp so neither pane double-pads.
        val tabletopExpandedWithBar = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.TABLETOP,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertEquals(0.dp, tabletopExpandedWithBar.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, tabletopExpandedWithBar.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(92.dp, tabletopExpandedWithBar.trailingTabletopBarBottomPadding)

        // PORTRAIT_STACKED expanded and collapsed with trailing bar.
        val portraitExpanded = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            showSecondary = true,
            hasTrailingTabletopBar = false,
        )
        assertEquals(0.dp, portraitExpanded.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(92.dp, portraitExpanded.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, portraitExpanded.trailingTabletopBarBottomPadding)

        val portraitCollapsed = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
            showSecondary = false,
            hasTrailingTabletopBar = true,
        )
        assertEquals(0.dp, portraitCollapsed.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(92.dp, portraitCollapsed.trailingTabletopBarBottomPadding)

        // BOOK with leading-pane-only bottom dock ON: trailing pane clears bottom padding.
        val bookLeadingDock = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.BOOK,
            showSecondary = true,
            leadingPaneBottomDockOnly = true,
        )
        assertEquals(16.dp, bookLeadingDock.primaryOverlayInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, bookLeadingDock.primaryOverlayInsets.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(92.dp, bookLeadingDock.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, bookLeadingDock.secondaryOverlayInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(8.dp, bookLeadingDock.secondaryOverlayInsets.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, bookLeadingDock.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, bookLeadingDock.trailingTabletopBarBottomPadding)

        // BOOK with leading-pane-only bottom dock OFF: both panes keep bottom padding.
        val bookFullDock = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Rtl,
            splitMode = SplitCockpitMode.BOOK,
            showSecondary = true,
            leadingPaneBottomDockOnly = false,
        )
        assertEquals(92.dp, bookFullDock.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(92.dp, bookFullDock.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(16.dp, bookFullDock.primaryOverlayInsets.calculateStartPadding(LayoutDirection.Rtl))
        assertEquals(8.dp, bookFullDock.secondaryOverlayInsets.calculateEndPadding(LayoutDirection.Rtl))

        // WIDE_HORIZONTAL keeps bottom on both panes even if leadingPaneBottomDockOnly is passed.
        val wideHorizontal = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            showSecondary = true,
            leadingPaneBottomDockOnly = true,
        )
        assertEquals(92.dp, wideHorizontal.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(92.dp, wideHorizontal.secondaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, wideHorizontal.primaryOverlayInsets.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, wideHorizontal.secondaryOverlayInsets.calculateStartPadding(LayoutDirection.Ltr))

        // TABLETOP collapsed without trailing bar on occluding hinge keeps 0.dp bottom inset above hinge.
        val tabletopCollapsedOccludingNoBar = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.TABLETOP,
            showSecondary = false,
            hasTrailingTabletopBar = false,
            isOccludingHinge = true,
        )
        assertEquals(0.dp, tabletopCollapsedOccludingNoBar.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(24.dp, tabletopCollapsedOccludingNoBar.primaryOverlayInsets.calculateTopPadding())
        assertEquals(0.dp, tabletopCollapsedOccludingNoBar.trailingTabletopBarBottomPadding)

        // TABLETOP collapsed without trailing bar on non-occluding hinge expands full height and receives overlayBottom.
        val tabletopCollapsedFlexibleNoBar = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.TABLETOP,
            showSecondary = false,
            hasTrailingTabletopBar = false,
            isOccludingHinge = false,
        )
        assertEquals(92.dp, tabletopCollapsedFlexibleNoBar.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(24.dp, tabletopCollapsedFlexibleNoBar.primaryOverlayInsets.calculateTopPadding())
        assertEquals(0.dp, tabletopCollapsedFlexibleNoBar.trailingTabletopBarBottomPadding)

        // BOOK collapsed on occluding hinge preserves leading-pane seam (end = 0.dp) so content stays pinned to the hinge.
        val bookCollapsedOccluding = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.BOOK,
            showSecondary = false,
            leadingPaneBottomDockOnly = true,
            isOccludingHinge = true,
        )
        assertEquals(16.dp, bookCollapsedOccluding.primaryOverlayInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(0.dp, bookCollapsedOccluding.primaryOverlayInsets.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(92.dp, bookCollapsedOccluding.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, bookCollapsedOccluding.secondaryOverlayInsets.calculateBottomPadding())

        // BOOK collapsed on non-occluding hinge expands full width and preserves all overlay insets.
        val bookCollapsedFlexible = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.BOOK,
            showSecondary = false,
            leadingPaneBottomDockOnly = true,
            isOccludingHinge = false,
        )
        assertEquals(16.dp, bookCollapsedFlexible.primaryOverlayInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(24.dp, bookCollapsedFlexible.primaryOverlayInsets.calculateTopPadding())
        assertEquals(8.dp, bookCollapsedFlexible.primaryOverlayInsets.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(92.dp, bookCollapsedFlexible.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, bookCollapsedFlexible.secondaryOverlayInsets.calculateBottomPadding())

        // Single-pane (showSecondary = false without trailing bar): primary keeps all overlay insets.
        val singlePane = resolveFoldableSplitOverlayInsets(
            overlayInsets = overlay,
            layoutDirection = LayoutDirection.Ltr,
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
            showSecondary = false,
            hasTrailingTabletopBar = false,
        )
        assertEquals(16.dp, singlePane.primaryOverlayInsets.calculateStartPadding(LayoutDirection.Ltr))
        assertEquals(24.dp, singlePane.primaryOverlayInsets.calculateTopPadding())
        assertEquals(8.dp, singlePane.primaryOverlayInsets.calculateEndPadding(LayoutDirection.Ltr))
        assertEquals(92.dp, singlePane.primaryOverlayInsets.calculateBottomPadding())
        assertEquals(0.dp, singlePane.trailingTabletopBarBottomPadding)
    }

    @Test
    fun resolveBookLeadingPaneWidthDp_respectsOcclusionPolicyWhenBookSplitCollapsed() {
        val density = Density(1f)
        val flexibleBook = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 312, top = 0, right = 328, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.NONE,
        )
        val occludingBook = flexibleBook.copy(occlusionType = FoldingFeature.OcclusionType.FULL)

        assertEquals(
            312.dp,
            resolveBookLeadingPaneWidthDp(
                posture = flexibleBook,
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                isBookSplitCollapsed = false,
            ),
        )
        assertNull(
            "Non-occluding collapsed BOOK split must unclamp shell chrome",
            resolveBookLeadingPaneWidthDp(
                posture = flexibleBook,
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                isBookSplitCollapsed = true,
            ),
        )
        assertEquals(
            312.dp,
            resolveBookLeadingPaneWidthDp(
                posture = occludingBook,
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                isBookSplitCollapsed = false,
            ),
        )
        assertEquals(
            312.dp,
            resolveBookLeadingPaneWidthDp(
                posture = occludingBook,
                viewportWidthDp = 640.dp,
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                isBookSplitCollapsed = true,
            ),
        )
    }

    @Test
    fun resolveRootBookSplitCollapsed_tracksWorldAndNonWorldCollapseStates() {
        assertFalse(
            resolveRootBookSplitCollapsed(
                destination = NavDestination.WORLD,
                splitCockpitEnabled = true,
                sidePaneVisible = false,
                pocketModeEnabled = false,
                zenMode = false,
            ),
        )
        assertTrue(
            resolveRootBookSplitCollapsed(
                destination = NavDestination.WORLD,
                splitCockpitEnabled = false,
                sidePaneVisible = true,
                pocketModeEnabled = false,
                zenMode = false,
            ),
        )
        assertTrue(
            resolveRootBookSplitCollapsed(
                destination = NavDestination.WORLD,
                splitCockpitEnabled = true,
                sidePaneVisible = true,
                pocketModeEnabled = true,
                zenMode = false,
            ),
        )
        assertTrue(
            resolveRootBookSplitCollapsed(
                destination = NavDestination.WORLD,
                splitCockpitEnabled = true,
                sidePaneVisible = true,
                pocketModeEnabled = false,
                zenMode = true,
            ),
        )
        assertFalse(
            resolveRootBookSplitCollapsed(
                destination = NavDestination.CHAT,
                splitCockpitEnabled = false,
                sidePaneVisible = true,
                pocketModeEnabled = false,
                zenMode = false,
            ),
        )
        assertTrue(
            resolveRootBookSplitCollapsed(
                destination = NavDestination.CHAT,
                splitCockpitEnabled = true,
                sidePaneVisible = false,
                pocketModeEnabled = false,
                zenMode = false,
            ),
        )
    }

    @Test
    fun resolveTabletopSplitLayout_accountsForBottomOverlayHeightInHingeAndImeChecks() {
        val centeredHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        // Pre-IME with 92dp floating dock: live height is still 800dp, hinge stays at 390..410,
        // physical trailing space below hinge is 390dp (decoupled from floating dock height),
        // and trailing bar remains visible.
        val floatingPreIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 800f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomOverlayHeightDp = 92f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        val preImeGeometry = requireNotNull(floatingPreIme.structuralGeometry)
        assertEquals(390f, preImeGeometry.leadingSizePx, 0.01f)
        assertEquals(20f, preImeGeometry.hingeGapPx, 0.01f)
        assertEquals(390f, preImeGeometry.trailingSizePx, 0.01f)
        assertTrue(floatingPreIme.showTrailingTabletopBar)
        assertFalse(floatingPreIme.relocateFocusedPaneAboveHinge)

        // IME shrinks container from 800 -> 630 (220dp below hinge). Without bottom overlay,
        // 220dp >= 169dp would keep the bar and 220dp >= 200dp would avoid relocation; with 92dp
        // bottom overlay, 220dp < 261dp suppresses the bar and 220dp < 292dp relocates above hinge.
        val floatingImeShrunk = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 630f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomOverlayHeightDp = 92f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertEquals(preImeGeometry, floatingImeShrunk.structuralGeometry)
        assertFalse(floatingImeShrunk.showTrailingTabletopBar)
        assertTrue(floatingImeShrunk.relocateFocusedPaneAboveHinge)
        assertEquals(390f, requireNotNull(floatingImeShrunk.relocatedUpperPaneHeightPx), 0.01f)

        // Floating overlay and keyboard clipping must compose without moving the physical fold.
        for ((liveHeight, expectedLeading, expectedGap) in listOf(
            Triple(400f, 390f, 10f),
            Triple(300f, 300f, 0f),
        )) {
            val clipped = resolveTabletopSplitLayout(
                posture = centeredHinge,
                density = 1f,
                containerOriginInWindowYPx = 0f,
                liveContainerHeightPx = liveHeight,
                structuralWindowHeightDp = 800f,
                useWindowLayoutHeight = true,
                bottomOverlayHeightDp = 92f,
                showSecondary = true,
                hasTrailingTabletopBar = true,
            )
            assertEquals(preImeGeometry, clipped.structuralGeometry)
            assertEquals(expectedLeading, requireNotNull(clipped.effectiveLeadingSizePx), 0.01f)
            assertEquals(expectedGap, clipped.effectiveHingeGapPx, 0.01f)
            assertFalse(clipped.showTrailingTabletopBar)
            assertTrue(clipped.relocateFocusedPaneAboveHinge)
        }

        // Compact tabletop / low hinge where raw physical space below hinge is 180dp (>= 120dp)
        // keeps physical hinge geometry active even when a 92dp floating dock overlays the bottom,
        // and enables IME relocation when the keyboard shrinks the container.
        val lowHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 600, right = 600, bottom = 620),
            isSeparating = true,
        )
        val lowHingeWithDock = resolveTabletopSplitLayout(
            posture = lowHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 800f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomOverlayHeightDp = 92f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        val lowHingeGeometry = requireNotNull(lowHingeWithDock.structuralGeometry)
        assertEquals(600f, lowHingeGeometry.leadingSizePx, 0.01f)
        assertEquals(20f, lowHingeGeometry.hingeGapPx, 0.01f)
        assertEquals(180f, lowHingeGeometry.trailingSizePx, 0.01f)
        assertFalse(lowHingeWithDock.relocateFocusedPaneAboveHinge)

        val lowHingeWithDockIme = resolveTabletopSplitLayout(
            posture = lowHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 700f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomOverlayHeightDp = 92f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertEquals(lowHingeGeometry, lowHingeWithDockIme.structuralGeometry)
        assertTrue(lowHingeWithDockIme.relocateFocusedPaneAboveHinge)
        assertEquals(600f, requireNotNull(lowHingeWithDockIme.relocatedUpperPaneHeightPx), 0.01f)
        assertFalse(lowHingeWithDockIme.showTrailingTabletopBar)

        // Truly invalid physical hinge (< 120dp raw space below hinge) still returns null geometry.
        val tooLowHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 690, right = 600, bottom = 710),
            isSeparating = true,
        )
        val tooLowHingeWithDock = resolveTabletopSplitLayout(
            posture = tooLowHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 800f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            bottomOverlayHeightDp = 92f,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertNull(tooLowHingeWithDock.structuralGeometry)
    }

    @Test
    fun shouldUseSingleColumnLayout_collapsesOnNarrowPhoneAndLargeFontScale() {
        // Narrow 320dp phone collapses even at 1.0x text scale.
        assertTrue(shouldUseSingleColumnLayout(containerWidth = 320.dp, effectiveFontScale = 1.0f))
        assertEquals(1, resolveAdaptiveColumnCount(containerWidth = 320.dp, effectiveFontScale = 1.0f))

        // Standard 411dp phone and 840dp tablet keep 2 columns at 1.0x and 1.3x.
        assertFalse(shouldUseSingleColumnLayout(containerWidth = 360.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldUseSingleColumnLayout(containerWidth = 411.dp, effectiveFontScale = 1.3f))
        assertEquals(2, resolveAdaptiveColumnCount(containerWidth = 840.dp, effectiveFontScale = 1.0f))

        // 1.5x and 2.0x text scales collapse to 1 column even on wide tablets.
        assertTrue(shouldUseSingleColumnLayout(containerWidth = 411.dp, effectiveFontScale = 1.5f))
        assertTrue(shouldUseSingleColumnLayout(containerWidth = 840.dp, effectiveFontScale = 2.0f))
        assertEquals(1, resolveAdaptiveColumnCount(containerWidth = 840.dp, effectiveFontScale = 2.0f))
        assertEquals(1, resolveAdaptiveColumnCount(containerWidth = 840.dp, effectiveFontScale = 1.0f, maxColumns = 1))
    }

    @Test
    fun shouldUseExpandedInlineRow_stacksOnNarrowContainersAndLargeFontScale() {
        // Narrow phone (320dp) always stacks.
        assertFalse(shouldUseExpandedInlineRow(containerWidth = 320.dp, effectiveFontScale = 1.0f))

        // Standard phone (411dp) and tablet (840dp) allow inline rows below 1.5x.
        assertTrue(shouldUseExpandedInlineRow(containerWidth = 360.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldUseExpandedInlineRow(containerWidth = 411.dp, effectiveFontScale = 1.3f))
        assertTrue(shouldUseExpandedInlineRow(containerWidth = 840.dp, effectiveFontScale = 1.0f))

        // 1.5x and 2.0x font scale stack vertically even on wide containers.
        assertFalse(shouldUseExpandedInlineRow(containerWidth = 411.dp, effectiveFontScale = 1.5f))
        assertFalse(shouldUseExpandedInlineRow(containerWidth = 840.dp, effectiveFontScale = 2.0f))
    }

    @Test
    fun shouldUseCompactHeaderLayout_wrapsBelowThresholdAndAboveHeaderFontScale() {
        // Narrow phone and compact tablet pane wrap header actions.
        assertTrue(shouldUseCompactHeaderLayout(containerWidth = 320.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldUseCompactHeaderLayout(containerWidth = 679.dp, effectiveFontScale = 1.0f))

        // Wide tablet (>= 680dp) stays expanded at normal and 1.3x font scale.
        assertFalse(shouldUseCompactHeaderLayout(containerWidth = 680.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldUseCompactHeaderLayout(containerWidth = 840.dp, effectiveFontScale = 1.3f))

        // Large text (> 1.3x, e.g. 1.5x / 2.0x) wraps header even on wide tablets.
        assertTrue(shouldUseCompactHeaderLayout(containerWidth = 840.dp, effectiveFontScale = 1.5f))
        assertTrue(shouldUseCompactHeaderLayout(containerWidth = 1024.dp, effectiveFontScale = 2.0f))
    }

    @Test
    fun resolveTabletopSplitLayout_relocatesFocusedPaneAboveHingeWhenImeStarvesLowerPane() {
        val centeredHinge = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        // Pre-IME (full 800dp): lower pane has 390dp >= 200dp -> no relocation.
        val preIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 800f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertFalse(preIme.relocateFocusedPaneAboveHinge)
        assertNull(preIme.relocatedUpperPaneHeightPx)
        assertTrue(preIme.showTrailingTabletopBar)

        // Small IME (800 -> 610): lower pane has 200dp == DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP -> stays split.
        val atThresholdIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 610f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertFalse(atThresholdIme.relocateFocusedPaneAboveHinge)
        assertNull(atThresholdIme.relocatedUpperPaneHeightPx)
        assertTrue(atThresholdIme.showTrailingTabletopBar)

        // Starved IME (800 -> 460): lower pane drops to 50dp < 200dp -> enters upper-pane relocation.
        val starvedIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 460f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertTrue(starvedIme.relocateFocusedPaneAboveHinge)
        assertEquals(390f, requireNotNull(starvedIme.relocatedUpperPaneHeightPx), 0.01f)
        assertFalse(starvedIme.showTrailingTabletopBar)

        // Extreme IME (800 -> 300): clamps relocated upper pane to liveContainerHeightPx (300dp <= 390dp).
        val extremeIme = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 300f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertTrue(extremeIme.relocateFocusedPaneAboveHinge)
        assertEquals(300f, requireNotNull(extremeIme.relocatedUpperPaneHeightPx), 0.01f)
        assertFalse(extremeIme.showTrailingTabletopBar)

        // Closing keyboard (460 -> 800): restores full hinge geometry and disables relocation.
        val restored = resolveTabletopSplitLayout(
            posture = centeredHinge,
            density = 1f,
            containerOriginInWindowYPx = 0f,
            liveContainerHeightPx = 800f,
            structuralWindowHeightDp = 800f,
            useWindowLayoutHeight = true,
            showSecondary = true,
            hasTrailingTabletopBar = true,
        )
        assertFalse(restored.relocateFocusedPaneAboveHinge)
        assertNull(restored.relocatedUpperPaneHeightPx)
        assertEquals(preIme.structuralGeometry, restored.structuralGeometry)
        assertTrue(restored.showTrailingTabletopBar)
    }

    @Test
    fun resolveAdaptiveTileColumnCount_scalesAcrossOneToFourColumns() {
        // Layout packs: minColumnWidth = 176.dp, spacing = 8.dp, maxColumns = 4
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 320.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 176.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 359.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 176.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            2,
            resolveAdaptiveTileColumnCount(
                containerWidth = 360.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 176.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            3,
            resolveAdaptiveTileColumnCount(
                containerWidth = 640.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 176.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            4,
            resolveAdaptiveTileColumnCount(
                containerWidth = 728.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 176.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            4,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1280.dp,
                effectiveFontScale = 1.3f,
                minColumnWidth = 176.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )

        // Colour presets: minColumnWidth = 260.dp, spacing = 8.dp, maxColumns = 3
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 412.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 260.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 3,
            ),
        )
        assertEquals(
            2,
            resolveAdaptiveTileColumnCount(
                containerWidth = 640.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 260.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 3,
            ),
        )
        assertEquals(
            3,
            resolveAdaptiveTileColumnCount(
                containerWidth = 860.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 260.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 3,
            ),
        )
    }

    @Test
    fun resolveAdaptiveTileColumnCount_scalesWideGridGalleriesUpToEightColumns() {
        // Inventory wide grid: minColumnWidth = 136.dp, spacing = 8.dp, maxColumns = 8
        assertEquals(
            7,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1024.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 136.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )
        assertEquals(
            8,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1280.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 136.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )
        assertEquals(
            8,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1600.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 136.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )

        // Saved & offline outfits wide grid: minColumnWidth = 156.dp, spacing = 8.dp, maxColumns = 8
        assertEquals(
            6,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1024.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 156.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )
        assertEquals(
            7,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1280.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 156.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )

        // Starters wide grid: minColumnWidth = 180.dp, spacing = 8.dp, maxColumns = 8
        assertEquals(
            6,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1280.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 180.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )

        // Large font scale still collapses wide grids to a single column.
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1280.dp,
                effectiveFontScale = 1.5f,
                minColumnWidth = 136.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 8,
            ),
        )
    }

    @Test
    fun resolveAdaptiveTileColumnCount_collapsesOnLargeFontScaleAndGuardsInvalidInputs() {
        // Collapses to 1 column at 1.5x and 2.0x font scale even on wide viewports.
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1024.dp,
                effectiveFontScale = 1.5f,
                minColumnWidth = 160.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1024.dp,
                effectiveFontScale = 2.0f,
                minColumnWidth = 160.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 4,
            ),
        )

        // maxColumns <= 1 always returns 1.
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1024.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 160.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 1,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 1024.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 160.dp,
                horizontalSpacing = 8.dp,
                maxColumns = 0,
            ),
        )

        // Non-positive or sub-minColumnWidth container widths return 1.
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 0.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 160.dp,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = (-100).dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 160.dp,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 159.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 160.dp,
            ),
        )

        // Non-positive minColumnWidth returns 1.
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 800.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = 0.dp,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = 800.dp,
                effectiveFontScale = 1.0f,
                minColumnWidth = (-16).dp,
            ),
        )

        // Non-finite font scale falls back safely to 1.0f; negative/non-finite spacing clamps to 0.dp.
        assertEquals(
            4,
            resolveAdaptiveTileColumnCount(
                containerWidth = 800.dp,
                effectiveFontScale = Float.NaN,
                minColumnWidth = 160.dp,
                horizontalSpacing = (-8).dp,
                maxColumns = 4,
            ),
        )
        assertEquals(
            4,
            resolveAdaptiveTileColumnCount(
                containerWidth = 800.dp,
                effectiveFontScale = Float.POSITIVE_INFINITY,
                minColumnWidth = 160.dp,
                horizontalSpacing = Dp.Unspecified,
                maxColumns = 4,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveTileColumnCount(
                containerWidth = Dp.Unspecified,
                effectiveFontScale = 1.0f,
                minColumnWidth = 160.dp,
                maxColumns = 4,
            ),
        )
    }

    @Test
    fun shouldFoldSearchFilterHeaderIntoList_handlesCompactHeightImePortraitAndLargeFont() {
        // Compact-height landscape (< 480.dp) and IME-reduced (< 280.dp) fold into LazyColumn.
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 479.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 360.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 279.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 180.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 0.dp, effectiveFontScale = 1.0f))

        // Standard portrait and tablet heights stay pinned at normal font scales.
        assertFalse(shouldFoldSearchFilterHeaderIntoList(availableHeight = 480.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldFoldSearchFilterHeaderIntoList(availableHeight = 891.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldFoldSearchFilterHeaderIntoList(availableHeight = 1024.dp, effectiveFontScale = 1.49f))

        // Large font scales (>= 1.5f) fold even on tall viewports.
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 891.dp, effectiveFontScale = 1.5f))
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = 1024.dp, effectiveFontScale = 2.0f))

        // Unspecified height and non-finite font scale degrade safely.
        assertFalse(shouldFoldSearchFilterHeaderIntoList(availableHeight = Dp.Unspecified, effectiveFontScale = 1.0f))
        assertTrue(shouldFoldSearchFilterHeaderIntoList(availableHeight = Dp.Unspecified, effectiveFontScale = 1.5f))
        assertFalse(shouldFoldSearchFilterHeaderIntoList(availableHeight = 891.dp, effectiveFontScale = Float.NaN))
        assertFalse(shouldFoldSearchFilterHeaderIntoList(availableHeight = 891.dp, effectiveFontScale = Float.POSITIVE_INFINITY))
    }

    @Test
    fun shouldStackDebugFilterToggleAndSettingValue_handlesNarrowWidthsAndLargeFont() {
        // 320dp phone stacks both filter toggle and setting value.
        assertTrue(shouldStackDebugFilterToggle(availableWidth = 320.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldStackDebugSettingValue(availableWidth = 320.dp, effectiveFontScale = 1.0f))

        // 360dp phone stacks filter toggle, keeps setting value side-by-side with bounded max width.
        assertTrue(shouldStackDebugFilterToggle(availableWidth = 360.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldStackDebugSettingValue(availableWidth = 360.dp, effectiveFontScale = 1.0f))

        // 400dp+ stays side-by-side at normal font scale.
        assertFalse(shouldStackDebugFilterToggle(availableWidth = 400.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldStackDebugSettingValue(availableWidth = 400.dp, effectiveFontScale = 1.0f))

        // Large font scale (>= 1.5f) stacks both even on wider viewports.
        assertTrue(shouldStackDebugFilterToggle(availableWidth = 640.dp, effectiveFontScale = 1.5f))
        assertTrue(shouldStackDebugSettingValue(availableWidth = 640.dp, effectiveFontScale = 2.0f))

        // Unspecified width and non-finite font scale degrade safely.
        assertFalse(shouldStackDebugFilterToggle(availableWidth = Dp.Unspecified, effectiveFontScale = 1.0f))
        assertFalse(shouldStackDebugSettingValue(availableWidth = 480.dp, effectiveFontScale = Float.NaN))
    }

    @Test
    fun shouldStackTextureConsoleSearchAndSort_handlesNarrowWidthsAndLargeFont() {
        assertTrue(shouldStackTextureConsoleSearchAndSort(availableWidth = 320.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldStackTextureConsoleSearchAndSort(availableWidth = 400.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldStackTextureConsoleSearchAndSort(availableWidth = 640.dp, effectiveFontScale = 1.5f))
        assertFalse(shouldStackTextureConsoleSearchAndSort(availableWidth = Dp.Unspecified, effectiveFontScale = 1.0f))
        assertFalse(shouldStackTextureConsoleSearchAndSort(availableWidth = 480.dp, effectiveFontScale = Float.NaN))
    }

    @Test
    fun shouldWrapLoginTopBar_wrapsBelow480dpAndAtLargeFontScale() {
        assertTrue(shouldWrapLoginTopBar(containerWidth = 360.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldWrapLoginTopBar(containerWidth = 479.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldWrapLoginTopBar(containerWidth = 480.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldWrapLoginTopBar(containerWidth = 520.dp))
        assertFalse(shouldWrapLoginTopBar(containerWidth = 640.dp, effectiveFontScale = 1.0f))
        assertFalse(shouldWrapLoginTopBar(containerWidth = 1100.dp, effectiveFontScale = 1.0f))
        assertTrue(shouldWrapLoginTopBar(containerWidth = 1100.dp, effectiveFontScale = 1.3f))
        assertFalse(shouldWrapLoginTopBar(containerWidth = 480.dp, effectiveFontScale = Float.NaN))
        assertFalse(shouldWrapLoginTopBar(containerWidth = 480.dp, effectiveFontScale = -1.0f))
    }

    @Test
    fun shouldWrapBookLoginTopBar_delegatesToShouldWrapLoginTopBarForBookPaneWidths() {
        // Book-pane widths below 480dp must wrap (matching LOGIN_TOP_BAR_WRAP_MIN_WIDTH = 480dp).
        assertTrue(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 360.dp,
                fallbackLeadingPaneWidthDp = 700.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 479.dp,
                fallbackLeadingPaneWidthDp = 700.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        // 480dp+ stays single-row at normal scale, but wraps at large font scale (>= 1.3f).
        assertFalse(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 480.dp,
                fallbackLeadingPaneWidthDp = 400.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 520.dp,
                fallbackLeadingPaneWidthDp = 400.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 480.dp,
                fallbackLeadingPaneWidthDp = 700.dp,
                effectiveFontScale = 1.3f,
            ),
        )
        // Null leading pane span falls back to fallbackLeadingPaneWidthDp.
        assertTrue(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = null,
                fallbackLeadingPaneWidthDp = 360.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        assertTrue(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = null,
                fallbackLeadingPaneWidthDp = 479.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        assertFalse(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = null,
                fallbackLeadingPaneWidthDp = 480.dp,
                effectiveFontScale = 1.0f,
            ),
        )
        // Non-finite and negative font scales degrade safely to 1.0f.
        assertTrue(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 420.dp,
                fallbackLeadingPaneWidthDp = 700.dp,
                effectiveFontScale = Float.NaN,
            ),
        )
        assertFalse(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 480.dp,
                fallbackLeadingPaneWidthDp = 400.dp,
                effectiveFontScale = Float.NaN,
            ),
        )
        assertFalse(
            shouldWrapBookLoginTopBar(
                leadingPaneWidthDp = 480.dp,
                fallbackLeadingPaneWidthDp = 400.dp,
                effectiveFontScale = -1.0f,
            ),
        )
    }

    @Test
    fun shouldFoldChatTopChromeIntoTranscript_scalesThresholdWithFontScale() {
        // 1.0x behaviour is unchanged: fold only under 280.dp.
        assertTrue(shouldFoldChatTopChromeIntoTranscript(availableHeight = 279.dp))
        assertFalse(shouldFoldChatTopChromeIntoTranscript(availableHeight = 280.dp))
        assertFalse(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 292.dp, effectiveFontScale = 1.0f),
        )
        // Foldable-tabletop split pane at 1.5x: ~292.dp left the transcript at
        // 71.dp (under the 72.dp minimum); the scaled 420.dp threshold folds.
        assertTrue(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 292.dp, effectiveFontScale = 1.5f),
        )
        assertTrue(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 419.dp, effectiveFontScale = 1.5f),
        )
        assertFalse(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 420.dp, effectiveFontScale = 1.5f),
        )
        assertTrue(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 559.dp, effectiveFontScale = 2.0f),
        )
        assertFalse(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 700.dp, effectiveFontScale = 2.0f),
        )
        // Small or invalid scales never shrink the 1.0x threshold.
        assertTrue(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 279.dp, effectiveFontScale = 0.85f),
        )
        assertFalse(
            shouldFoldChatTopChromeIntoTranscript(availableHeight = 292.dp, effectiveFontScale = Float.NaN),
        )
    }

    @Test
    fun shouldStackCompactRosterActions_respectsRaisedThresholdsAndFontScale() {
        // Moderation rows stack on 320dp phones and anything under 360dp, stay inline at 360dp+ at 1.0x.
        assertTrue(shouldStackCompactRosterActions(containerWidth = 320.dp, canModerate = true, effectiveFontScale = 1.0f))
        assertTrue(shouldStackCompactRosterActions(containerWidth = 359.dp, canModerate = true, effectiveFontScale = 1.0f))
        assertFalse(shouldStackCompactRosterActions(containerWidth = 360.dp, canModerate = true, effectiveFontScale = 1.0f))
        assertFalse(shouldStackCompactRosterActions(containerWidth = 480.dp, canModerate = true, effectiveFontScale = 1.0f))

        // Non-moderation rows stack below 280dp, stay inline at 280dp+ at 1.0x.
        assertTrue(shouldStackCompactRosterActions(containerWidth = 279.dp, canModerate = false, effectiveFontScale = 1.0f))
        assertFalse(shouldStackCompactRosterActions(containerWidth = 280.dp, canModerate = false, effectiveFontScale = 1.0f))

        // Large text scale (>= 1.5x) forces stacking even on wide containers.
        assertTrue(shouldStackCompactRosterActions(containerWidth = 480.dp, canModerate = true, effectiveFontScale = 1.5f))
        assertTrue(shouldStackCompactRosterActions(containerWidth = 480.dp, canModerate = false, effectiveFontScale = 2.0f))
        assertFalse(shouldStackCompactRosterActions(containerWidth = 480.dp, canModerate = true, effectiveFontScale = Float.NaN))
    }

    @Test
    fun shoppingWishlistTwoColumnThreshold_keeps360dpPhonesSingleColumn() {
        assertTrue(SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH >= 400.dp)
        assertEquals(
            1,
            resolveAdaptiveColumnCount(
                containerWidth = 320.dp,
                effectiveFontScale = 1.0f,
                maxColumns = 2,
                minTwoColumnWidth = SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveColumnCount(
                containerWidth = 360.dp,
                effectiveFontScale = 1.0f,
                maxColumns = 2,
                minTwoColumnWidth = SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH,
            ),
        )
        assertEquals(
            2,
            resolveAdaptiveColumnCount(
                containerWidth = 400.dp,
                effectiveFontScale = 1.0f,
                maxColumns = 2,
                minTwoColumnWidth = SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH,
            ),
        )
        assertEquals(
            1,
            resolveAdaptiveColumnCount(
                containerWidth = 480.dp,
                effectiveFontScale = 1.5f,
                maxColumns = 2,
                minTwoColumnWidth = SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH,
            ),
        )
    }
}
