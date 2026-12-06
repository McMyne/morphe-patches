package app.template.patches.offerup

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch
import app.template.patches.shared.Constants.COMPATIBILITY_OFFERUP
import java.security.MessageDigest

/**
 * OfferUp home-feed ads are GraphQL modular tiles in the Hermes v98 bundle.
 *
 * Nulling a renderer leaves an empty 2-column cell, so ads are removed from the
 * tile arrays before `processAllItems` packs them:
 * 1. `tiles.map(dropAd).filter(identity)` — drop when lowercased `tileType`
 *    starts with `"ad"` or equals `banner` / `empty_state` (wire values are
 *    `AD_3P_*` / `BANNER`, not PascalCase).
 * 2. Skip module `feedIndex` splices so compacted listings are not re-gapped.
 * 3. `keepTile` filters FeedProvider / module-grid `.filter` calls the same way.
 *
 * Also nulls listing-page / Inbox / promo renderers (`InboxAd`, `GoogleBannerAd`,
 * `OUGoogleAd`, custom-native, Premium bar, ItemDetail ads). Does not unlock
 * Premium IAP. Signatures are unique prefixes in OfferUp 2026.38.0.
 *
 * McMyne fork addition: first-party Premium merchandising that survives the
 * ad nulls — the landing-page header merchandising banner (server content
 * card / PremiumBanner), the Account screen Premium entry point and menu
 * row, the My Listings "Sell more. Sell faster." strip, and the per-listing
 * "Sell 2x faster" action (the last two via targeted rewrites, not nulls,
 * so neighbouring seller actions stay intact).
 *
 * v1.1.1: the Item Dashboard (per-listing management screen) promote spots —
 * the bottom "Sell faster with promotions" card (the SellFasterBanner
 * component, nulled) and the "Sell 2x faster" button beside Mark sold
 * (a targeted rewrite inside SellingItemDashboardScreenInternal's
 * active-state branch only, so the sold-state Archive / Sell another /
 * Rate buyer actions and the Mark sold button itself stay intact).
 */
internal val hideAdsFeedTilesPatch = rawResourcePatch {
    compatibleWith(COMPATIBILITY_OFFERUP)

    execute {
        val bundlePath = "assets/index.android.bundle"
        val bundle = get(bundlePath)
        if (!bundle.exists()) {
            throw PatchException(
                "$bundlePath missing. Use merged/base APKs that include the Hermes bundle.",
            )
        }

        val bytes = bundle.readBytes()
        if (bytes.size < HERMES_FOOTER_SIZE) {
            throw PatchException("$bundlePath is too small to be a valid Hermes bundle.")
        }

        for ((label, signature) in FEED_TILE_SIGNATURES) {
            val at = bytes.findUnique(signature, label) ?: throw PatchException(
                "$label signature not found in $bundlePath. " +
                    "This patch only supports OfferUp 2026.38.0 (Hermes v98).",
            )
            RETURN_NULL.copyInto(bytes, destinationOffset = at)
        }

        for ((label, signature, body, size) in FEED_ARRAY_REWRITES) {
            val at = bytes.findUnique(signature, label) ?: throw PatchException(
                "$label signature not found in $bundlePath. " +
                    "This patch only supports OfferUp 2026.38.0 (Hermes v98).",
            )
            if (body.size > size) {
                throw PatchException("$label rewrite is larger than the original function.")
            }
            body.copyInto(bytes, destinationOffset = at)
            if (body.size < size) {
                java.util.Arrays.fill(bytes, at + body.size, at + size, NOP)
            }
        }

        val footerAt = bytes.size - HERMES_FOOTER_SIZE
        val digest = MessageDigest.getInstance("SHA-1").digest(bytes.copyOf(footerAt))
        digest.copyInto(bytes, destinationOffset = footerAt)

        bundle.writeBytes(bytes)
    }
}

private const val HERMES_FOOTER_SIZE = 20

/** Hermes v98: LoadConstNull r0; Ret r0. */
private val RETURN_NULL = byteArrayOf(0x94.toByte(), 0x00, 0x76, 0x00)

/** Hermes v98: AsyncBreakCheck. Harmless padding after Ret. */
private const val NOP: Byte = 0x7E

/**
 * Home-feed data-array rewrites for 2026.38.0.
 *
 * In this binary `0xB0` is JmpTrue Addr8 and `0xB2` is JmpFalse Addr8;
 * offsets are relative to the jump instruction start.
 *
 * Victims: f112430 (dropAd map cb, stolen from removeAdBannerIfNeeded),
 * f112429 (keepTile), f111211 (identity filter). Original map cb is f96711.
 */
private val FEED_ARRAY_REWRITES = listOf(
    FeedArrayRewrite(
        label = "transformTilesMapThenFilter",
        size = 69,
        signature = byteArrayOf(
            0x40, 0x00, 0x03, 0x89.toByte(), 0x01, 0x01, 0x37, 0x00,
            0x00, 0x01, 0x89.toByte(), 0x02, 0x02, 0x89.toByte(), 0x01, 0x03,
            0x37,
        ),
        // tiles.map(dropAd).filter(identity)
        body = byteArrayOf(
            0x40, 0x00, 0x03, 0x89.toByte(), 0x01, 0x01, 0x37, 0x00,
            0x00, 0x01, 0x89.toByte(), 0x02, 0x02, 0x89.toByte(), 0x01, 0x03,
            0x45, 0x01, 0x01, 0x01, 0x4E, 0x6E, 0x45, 0x01,
            0x01, 0x02, 0x4F, 0x6E, 0x37, 0x00, 0x02, 0x01,
            0x44, 0x03, 0x02, 0x03, 0xC5.toByte(), 0x85.toByte(), 0x04, 0x00,
            0x2E, 0xB7.toByte(), 0x01, 0x00, 0x6E, 0x01, 0x03, 0x02,
            0x04, 0x44, 0x03, 0x01, 0x00, 0x56, 0x85.toByte(), 0x04,
            0x00, 0x6B, 0xB2.toByte(), 0x01, 0x00, 0x6E, 0x00, 0x03,
            0x01, 0x04, 0x76, 0x00,
        ),
    ),
    FeedArrayRewrite(
        label = "dropAdGridItem",
        size = 88,
        signature = byteArrayOf(
            0x89.toByte(), 0x04, 0x01, 0x34, 0x03, 0x00, 0x3B, 0x03,
            0x03, 0x00, 0xB2.toByte(), 0x3D, 0x03, 0x94.toByte(), 0x01, 0x16,
        ),
        // Drop ad/banner/empty_state; else call original map cb f96711.
        body = byteArrayOf(
            0x89.toByte(), 0x02, 0x01, 0x45, 0x04, 0x02, 0x00, 0xA1.toByte(),
            0xDC.toByte(), 0xB2.toByte(), 0x4A, 0x04, 0x45, 0x05, 0x04, 0x01,
            0xF0.toByte(), 0x00, 0x6C, 0x01, 0x05, 0x04, 0x45, 0x05,
            0x01, 0x02, 0x17, 0x9B.toByte(), 0x90.toByte(), 0x00, 0xE3.toByte(), 0x41,
            0x6E, 0x03, 0x05, 0x01, 0x00, 0xB0.toByte(), 0x2E, 0x03,
            0x90.toByte(), 0x00, 0x95.toByte(), 0x98.toByte(), 0x17, 0x03, 0x01, 0x00,
            0xB0.toByte(), 0x23, 0x03, 0x91.toByte(), 0x00, 0x35, 0x66, 0x01,
            0x00, 0x17, 0x03, 0x01, 0x00, 0xB0.toByte(), 0x16, 0x03,
            0x34, 0x06, 0x00, 0x85.toByte(), 0x03, 0x06, 0xC7.toByte(), 0x79,
            0x01, 0x00, 0x93.toByte(), 0x01, 0x6E, 0x00, 0x03, 0x01,
            0x02, 0x76, 0x00, 0x93.toByte(), 0x00, 0x76, 0x00,
        ),
    ),
    // Skip module feedIndex splice (indices assume ads still in the list).
    FeedArrayRewrite(
        label = "skipModuleMergeInsert",
        size = 16,
        signature = byteArrayOf(
            0x44, 0x05, 0x06, 0x01, 0x2C, 0xB0.toByte(), 0x05, 0x05,
            0x76, 0x02, 0x45, 0x07, 0x04, 0x02, 0x33, 0x54,
        ),
        body = byteArrayOf(
            0x44, 0x05, 0x06, 0x01, 0x2C, 0xAF.toByte(), 0x03, 0x7E,
            0x76, 0x02, 0x45, 0x07, 0x04, 0x02, 0x33, 0x54,
        ),
    ),
    FeedArrayRewrite(
        label = "identityKeep",
        size = 17,
        signature = byteArrayOf(
            0x89.toByte(), 0x01, 0x01, 0x45, 0x01, 0x01, 0x00, 0xA1.toByte(),
            0xDC.toByte(), 0x13, 0x00, 0x01, 0x13, 0x00, 0x00, 0x76,
            0x00,
        ),
        body = byteArrayOf(
            0x89.toByte(), 0x00, 0x01, 0x76, 0x00,
        ),
    ),
    // removeAdBannerIfNeeded factory → identity so stealing f112430 is safe.
    FeedArrayRewrite(
        label = "unhookRemoveAdBannerFactory",
        size = 22,
        signature = byteArrayOf(
            0x01, 0x00, 0xDC.toByte(), 0x44, 0x78, 0x96.toByte(), 0x34, 0x01,
            0x00, 0x85.toByte(), 0x01, 0x01, 0x2E, 0xB7.toByte(), 0x01, 0x00,
            0x52, 0x00, 0x01, 0x00, 0x76, 0x00,
        ),
        body = byteArrayOf(
            0x01, 0x00, 0xDC.toByte(), 0x44, 0x78, 0x96.toByte(), 0x34, 0x01,
            0x00, 0x85.toByte(), 0x01, 0x01, 0x6B, 0xB2.toByte(), 0x01, 0x00,
            0x52, 0x00, 0x01, 0x00, 0x76, 0x00,
        ),
    ),
    FeedArrayRewrite(
        label = "keepTile",
        size = 78,
        signature = byteArrayOf(
            0x89.toByte(), 0x04, 0x01, 0x94.toByte(), 0x01, 0x16, 0x02, 0x04,
            0x01, 0x93.toByte(), 0x01, 0x93.toByte(), 0x03, 0xB0.toByte(), 0x07, 0x02,
        ),
        // Same tileType predicate as dropAd; filter keeps truthy.
        body = byteArrayOf(
            0x89.toByte(), 0x02, 0x01, 0x45, 0x04, 0x02, 0x00, 0xA1.toByte(),
            0xDC.toByte(), 0xB2.toByte(), 0x3B, 0x04, 0x45, 0x05, 0x04, 0x01,
            0xF0.toByte(), 0x00, 0x6C, 0x01, 0x05, 0x04, 0x45, 0x05,
            0x01, 0x02, 0x17, 0x9B.toByte(), 0x90.toByte(), 0x00, 0xE3.toByte(), 0x41,
            0x6E, 0x03, 0x05, 0x01, 0x00, 0xB0.toByte(), 0x1F, 0x03,
            0x90.toByte(), 0x00, 0x95.toByte(), 0x98.toByte(), 0x17, 0x03, 0x01, 0x00,
            0xB0.toByte(), 0x14, 0x03, 0x91.toByte(), 0x00, 0x35, 0x66, 0x01,
            0x00, 0x17, 0x03, 0x01, 0x00, 0xB0.toByte(), 0x07, 0x03,
            0x95.toByte(), 0x00, 0x76, 0x00, 0x96.toByte(), 0x00, 0x76, 0x00,
        ),
    ),
    // FeedProvider: looseTiles.filter(…) → filter(keepTile)
    FeedArrayRewrite(
        label = "looseTilesFilter",
        size = 12,
        signature = byteArrayOf(
            0x44, 0x06, 0x07, 0x02, 0x56, 0x85.toByte(), 0x05, 0x00,
            0x6B, 0xB2.toByte(), 0x01, 0x00,
        ),
        body = byteArrayOf(
            0x44, 0x06, 0x07, 0x02, 0x56, 0x85.toByte(), 0x05, 0x00,
            0x2D, 0xB7.toByte(), 0x01, 0x00,
        ),
    ),
    // Module grids: tiles.filter(…) → filter(keepTile)
    FeedArrayRewrite(
        label = "moduleTilesFilter",
        size = 12,
        signature = byteArrayOf(
            0x44, 0x0C, 0x0D, 0x0B, 0x56, 0x85.toByte(), 0x0B, 0x01,
            0xD0.toByte(), 0x79, 0x01, 0x00,
        ),
        body = byteArrayOf(
            0x44, 0x0C, 0x0D, 0x0B, 0x56, 0x85.toByte(), 0x0B, 0x01,
            0x2D, 0xB7.toByte(), 0x01, 0x00,
        ),
    ),
    // MyListingsListItemActionStack actions builder (McMyne fork addition):
    // never push the SellFaster action, so the per-listing "Sell 2x faster"
    // button disappears while Share / MarkSold / Archive etc. stay. The push
    // is guarded by two env booleans; forcing the first guard's register to
    // false (LoadConstFalse instead of LoadFromEnvironment) makes the
    // JmpFalseLong always skip the push block. r0 is reloaded before every
    // later guard, and the two AsyncBreakCheck bytes are inert padding.
    FeedArrayRewrite(
        label = "skipSellFasterAction",
        size = 47,
        signature = byteArrayOf(
            0x34, 0x07, 0x00, 0x08, 0x03, 0x00, 0x00, 0x3B,
            0x04, 0x07, 0x01, 0x3B, 0x02, 0x07, 0x04, 0xB1.toByte(),
            0x22, 0x05, 0x00, 0x00, 0x04, 0xB1.toByte(), 0x7A, 0x03,
            0x00, 0x00, 0x02, 0x3B, 0x00, 0x07, 0x07, 0xB3.toByte(),
            0xC5.toByte(), 0x00, 0x00, 0x00, 0x00, 0x3B, 0x00, 0x07,
            0x05, 0xB3.toByte(), 0xBB.toByte(), 0x00, 0x00, 0x00, 0x00,
        ),
        body = byteArrayOf(
            0x34, 0x07, 0x00, 0x08, 0x03, 0x00, 0x00, 0x3B,
            0x04, 0x07, 0x01, 0x3B, 0x02, 0x07, 0x04, 0xB1.toByte(),
            0x22, 0x05, 0x00, 0x00, 0x04, 0xB1.toByte(), 0x7A, 0x03,
            0x00, 0x00, 0x02, 0x96.toByte(), 0x00, 0x7E, 0x7E, 0xB3.toByte(),
            0xC5.toByte(), 0x00, 0x00, 0x00, 0x00, 0x3B, 0x00, 0x07,
            0x05, 0xB3.toByte(), 0xBB.toByte(), 0x00, 0x00, 0x00, 0x00,
        ),
    ),
    // Account screen LoggedInContent (McMyne fork addition): the Account
    // section children array gains the "OfferUp Premium" row via
    // DefineOwnInDenseArray at index 1 (its action content is
    // PremiumAccountMenuContent, its onClick openManagePremium). Replacing
    // that one define with a no-op Mov leaves a hole React skips, so the row
    // never renders; the neighbouring rows (Account settings, Public
    // profile, Custom profile link) are untouched.
    FeedArrayRewrite(
        label = "skipPremiumAccountMenuRow",
        size = 18,
        signature = byteArrayOf(
            0x52, 0x19, 0x23, 0x02, 0x6F, 0x19, 0x1F, 0x00,
            0x1B, 0x19, 0x5A, 0x17, 0x19, 0x01, 0x44, 0x1F,
            0x13, 0x40,
        ),
        body = byteArrayOf(
            0x52, 0x19, 0x23, 0x02, 0x6F, 0x19, 0x1F, 0x00,
            0x1B, 0x19, 0x10, 0x19, 0x19, 0x7E, 0x44, 0x1F,
            0x13, 0x40,
        ),
    ),
    // SellingItemDashboardScreenInternal, active (not-sold) branch
    // (McMyne fork addition, v1.1.1): in this state the secondary action
    // button is the "Sell 2x faster" promote button — its props are built
    // here (Promote start icon, testId
    // "item-dashboard-screen.sell-faster-button", sell2xFaster label) and
    // its visibility flag is loaded with `Mov r25, r4`. Replacing that Mov
    // with LoadConstFalse makes the render guard take the app's own
    // hidden path (a false child, which React ignores). The sold-state
    // branches load the same register separately, so Archive / Sell
    // another / Rate buyer are unaffected, and the primary Mark sold
    // button is guarded by a different register and stays untouched.
    FeedArrayRewrite(
        label = "skipDashboardSellFasterButton",
        size = 40,
        signature = byteArrayOf(
            0x45, 0x32, 0x19, 0x54, 0xFC.toByte(), 0x63, 0x91.toByte(), 0x31,
            0x15, 0x56, 0x01, 0x00, 0x91.toByte(), 0x35, 0xF8.toByte(), 0x1D,
            0x01, 0x00, 0x10, 0x33, 0x18, 0x10, 0x36, 0x16,
            0x10, 0x30, 0x14, 0x10, 0x34, 0x13, 0x95.toByte(), 0x20,
            0x10, 0x19, 0x04, 0xAF.toByte(), 0xE4.toByte(), 0x00, 0x00, 0x00,
        ),
        body = byteArrayOf(
            0x45, 0x32, 0x19, 0x54, 0xFC.toByte(), 0x63, 0x91.toByte(), 0x31,
            0x15, 0x56, 0x01, 0x00, 0x91.toByte(), 0x35, 0xF8.toByte(), 0x1D,
            0x01, 0x00, 0x10, 0x33, 0x18, 0x10, 0x36, 0x16,
            0x10, 0x30, 0x14, 0x10, 0x34, 0x13, 0x95.toByte(), 0x20,
            0x96.toByte(), 0x19, 0x7E, 0xAF.toByte(), 0xE4.toByte(), 0x00, 0x00, 0x00,
        ),
    ),
)

private data class FeedArrayRewrite(
    val label: String,
    val signature: ByteArray,
    val body: ByteArray,
    val size: Int,
)

/** Return-null entry points for listing-page / promo surfaces outside the home grid packer. */
private val FEED_TILE_SIGNATURES = listOf(
    "renderBannerFeedTile" to byteArrayOf(
        0x34, 0x01, 0x00, 0x89.toByte(), 0x04, 0x01, 0x3B, 0x02,
        0x01, 0x02, 0x44, 0x03, 0x02, 0x00, 0xBD.toByte(), 0x3B,
        0x02, 0x01, 0x00, 0x3B, 0x01, 0x01, 0x01, 0x5E,
        0x01, 0x01, 0x03, 0x93.toByte(), 0x00, 0x6E, 0x01, 0x02,
        0x00, 0x01, 0x45, 0x02, 0x01, 0x01, 0x6F,
    ),
    "renderEmptyStateFeedTile" to byteArrayOf(
        0x34, 0x01, 0x00, 0x89.toByte(), 0x02, 0x01, 0x44, 0x04,
        0x02, 0x00, 0x38, 0x3B,
    ),
    "renderSellerAdFeedTile" to byteArrayOf(
        0x34, 0x01, 0x00, 0x89.toByte(), 0x05, 0x01, 0x89.toByte(), 0x02,
        0x02, 0x45, 0x04,
    ),
    "renderGoogleDisplayAdFeedTile" to byteArrayOf(
        0x34, 0x01, 0x00, 0x3B, 0x02, 0x01, 0x02, 0x44,
        0x03, 0x02, 0x00, 0xBD.toByte(), 0x3B, 0x02, 0x01, 0x00,
        0x3B, 0x01, 0x01, 0x01, 0x5E, 0x01, 0x01, 0x03,
        0x93.toByte(), 0x00, 0x6E, 0x01, 0x02, 0x00, 0x01, 0x45,
        0x02, 0x01, 0x01, 0x06,
    ),
    "renderProductListingAdFeedTile" to byteArrayOf(
        0x34, 0x01, 0x00, 0x3B, 0x02, 0x01, 0x02, 0x44,
        0x03, 0x02, 0x00, 0xBD.toByte(), 0x3B, 0x02, 0x01, 0x04,
    ),
    "renderDynamicCustomNativeAdFeedTile" to byteArrayOf(
        0x34, 0x05, 0x00, 0x89.toByte(), 0x06, 0x02, 0x45, 0x03,
    ),
    "PremiumBanner" to byteArrayOf(
        0x34, 0x0A, 0x00, 0x40, 0x0B, 0x09, 0x89.toByte(), 0x08,
    ),
    "PremiumRotatingBanner" to byteArrayOf(
        0x34, 0x07, 0x00, 0x40, 0x08, 0x06, 0x89.toByte(), 0x05,
        0x01, 0x45,
    ),
    "SearchHouseAd" to byteArrayOf(
        0x34, 0x06, 0x00, 0x89.toByte(), 0x07, 0x01, 0x45, 0x0C,
        0x07, 0x00, 0x62,
    ),
    "EmptyStateBanner" to byteArrayOf(
        0x34, 0x04, 0x00, 0x89.toByte(), 0x03, 0x01, 0x44, 0x0B,
    ),
    "GoogleDisplayAdFeedTile" to byteArrayOf(
        0x34, 0x12, 0x00, 0x89.toByte(), 0x03, 0x01, 0x44, 0x0B,
    ),
    "SellerAdFeedTile" to byteArrayOf(
        0x89.toByte(), 0x09, 0x01, 0x44, 0x08, 0x09, 0x00, 0xEE.toByte(),
        0x93.toByte(),
    ),
    "CustomNativeAdTile" to byteArrayOf(
        0x34, 0x07, 0x00, 0x40, 0x0D, 0x03, 0x89.toByte(), 0x04,
    ),
    "DynamicCustomNativeAdModularFeedTile" to byteArrayOf(
        0x34, 0x04, 0x00, 0x41, 0x05, 0x05, 0x00, 0x00,
        0x00, 0x89.toByte(), 0x02, 0x01, 0x45,
    ),
    "DisplayCustomNativeAd" to byteArrayOf(
        0x34, 0x04, 0x00, 0x89.toByte(), 0x05, 0x01, 0x44, 0x15,
    ),
    "OUAdsPostXAd" to byteArrayOf(
        0x34, 0x0C, 0x00, 0x40, 0x0F, 0x12, 0x89.toByte(), 0x09,
    ),
    "ListingBannerAdItem" to byteArrayOf(
        0x34, 0x01, 0x00, 0x89.toByte(), 0x02, 0x01, 0x44, 0x07,
        0x02, 0x00, 0xEE.toByte(), 0x46,
    ),
    "ProductListingAdTile" to byteArrayOf(
        0x34, 0x07, 0x00, 0x89.toByte(), 0x05, 0x01, 0x44, 0x09,
    ),
    "ItemDetailAd" to byteArrayOf(
        0x34, 0x03, 0x00, 0x89.toByte(), 0x06, 0x01, 0x44, 0x10,
    ),
    "DynamicAd" to byteArrayOf(
        0x89.toByte(), 0x04, 0x01, 0x44, 0x10, 0x04, 0x00, 0xEE.toByte(),
        0x93.toByte(),
    ),
    "ItemDetailShelfAd" to byteArrayOf(
        0x34, 0x03, 0x00, 0x40, 0x0D, 0x04, 0x89.toByte(), 0x06,
    ),
    "ItemDetailGalleryAdTile" to byteArrayOf(
        0x89.toByte(), 0x03, 0x01, 0x44, 0x0E, 0x03, 0x00, 0xEE.toByte(),
        0x93.toByte(), 0x01,
    ),
    // Inbox alertsWithAds rows: Bing product card + Google banner / OUGoogleAd.
    "InboxAd" to byteArrayOf(
        0x34, 0x18, 0x00, 0x40, 0x02, 0x0E, 0x89.toByte(), 0x05,
        0x01, 0x44, 0x1F, 0x05, 0x00, 0xEE.toByte(), 0x44, 0x08,
        0x05, 0x01, 0x83.toByte(), 0x04, 0x29, 0x94.toByte(), 0x01, 0x03,
    ),
    // Real GoogleBannerAd (f61491) — wraps NativeGoogleAd + banner context.
    "GoogleBannerAd" to byteArrayOf(
        0x40, 0x04, 0x1A, 0x89.toByte(), 0x05, 0x01, 0x44, 0x09,
        0x05, 0x00, 0x6E, 0x44, 0x20, 0x05, 0x01, 0xD5.toByte(),
        0x37, 0x04, 0x00, 0x20, 0x45, 0x0A, 0x05, 0x02,
    ),
    // OUGoogleAd (f61312) — Inbox/feed Google display path when banner gate is off.
    "OUGoogleAd" to byteArrayOf(
        0x40, 0x0B, 0x3D, 0x89.toByte(), 0x06, 0x01, 0x45, 0x2B,
        0x06, 0x00, 0x33, 0x54, 0x37, 0x0B, 0x00, 0x2B,
        0x44, 0x12, 0x06, 0x01, 0xD5.toByte(), 0x37, 0x0B, 0x01,
    ),
    // OUGoogleAdCustomNative (f61481) — NativeGoogleAd custom-native slot.
    "OUGoogleAdCustomNative" to byteArrayOf(
        0x89.toByte(), 0x02, 0x01, 0x44, 0x0C, 0x02, 0x00, 0xEE.toByte(),
        0x93.toByte(), 0x00, 0xD5.toByte(), 0x08, 0x0C, 0x00, 0x90.toByte(), 0x0C,
        0xF0.toByte(), 0xB2.toByte(), 0x34, 0x27,
    ),
    // --- First-party Premium merchandising surfaces (McMyne fork addition) ---
    // Landing-page header slot: renders the server-driven home-feed content
    // card (e.g. "Start selling faster / Try 3-day free trial") or, when no
    // card is present, the PremiumBanner Browse variant. Merchandising only.
    "LandingPageHeaderMerchandisingBanner" to byteArrayOf(
        0x34, 0x03, 0x00, 0x89.toByte(), 0x04, 0x01, 0x3B, 0x02,
        0x03, 0x00, 0x3B, 0x01, 0x03, 0x01, 0x5E, 0x05,
        0x01, 0x02, 0x93.toByte(), 0x00, 0x6E, 0x05, 0x02, 0x00,
    ),
    // Account screen Premium banner row under the profile header
    // ("Enjoy Premium benefits for FREE"). Parent of the V2 redesign variant,
    // so nulling this covers both designs.
    "PremiumAccountEntryPoint" to byteArrayOf(
        0x34, 0x07, 0x00, 0x40, 0x08, 0x06, 0x89.toByte(), 0x05,
        0x01, 0x44, 0x09, 0x05, 0x00, 0x83.toByte(), 0x45, 0x10,
        0x05, 0x01, 0xF0.toByte(), 0xDA.toByte(), 0x37, 0x08, 0x00, 0x10,
    ),
    // Trailing content of the Account section's "OfferUp Premium" menu row:
    // the "Try for FREE" text and the Premium diamond icon. (The row itself is
    // dropped by the skipPremiumAccountMenuRow rewrite below.)
    "PremiumAccountMenuContent" to byteArrayOf(
        0x89.toByte(), 0x07, 0x01, 0x44, 0x0C, 0x07, 0x00, 0x83.toByte(),
        0x44, 0x06, 0x07, 0x01, 0xEE.toByte(), 0x93.toByte(), 0x00, 0xD5.toByte(),
        0x08, 0x06, 0x00, 0x90.toByte(), 0x06, 0xB4.toByte(), 0xC1.toByte(), 0x34,
    ),
    // My Listings promotion strip ("Sell more. Sell faster." + rocket icon +
    // chevron), fed by useMyListingsPromotionBanner / Promote Plus config.
    "MyListingsPromotionBanner" to byteArrayOf(
        0x34, 0x02, 0x00, 0x41, 0x0C, 0x01, 0x00, 0x00,
        0x00, 0x89.toByte(), 0x07, 0x01, 0x45, 0x04, 0x07, 0x00,
        0x46, 0xBE.toByte(), 0x44, 0x0B, 0x07, 0x01, 0xFC.toByte(), 0x44,
    ),
    // Item Dashboard bottom promo card (McMyne fork addition, v1.1.1):
    // title "Sell faster with promotions" (intl key
    // my-offers.item-dashboard.promo-banner-title), subtitle "Twice as
    // likely to sell", an in-banner "Sell 2x faster" button and a close
    // affordance — testIds item-dashboard-screen.sell-faster.*. Pure
    // promotion; the dashboard renders it as an optional child, so a null
    // return simply omits the card.
    "ItemDashboardSellFasterBanner" to byteArrayOf(
        0x34, 0x04, 0x00, 0x40, 0x05, 0x05, 0x89.toByte(), 0x03,
        0x01, 0x45, 0x06, 0x03, 0x00, 0x78, 0xDC.toByte(), 0x45,
        0x09, 0x03, 0x01, 0x85.toByte(), 0x5C, 0x37, 0x05, 0x00,
    ),
)

/** Returns one match, null for none, and rejects signatures that are not unique. */
private fun ByteArray.findUnique(pattern: ByteArray, label: String): Int? {
    if (pattern.isEmpty() || pattern.size > size) return null

    var found: Int? = null
    val last = size - pattern.size
    outer@ for (i in 0..last) {
        for (j in pattern.indices) {
            if (this[i + j] != pattern[j]) continue@outer
        }
        if (found != null) {
            throw PatchException("$label signature matched more than once; refusing to patch.")
        }
        found = i
    }
    return found
}
