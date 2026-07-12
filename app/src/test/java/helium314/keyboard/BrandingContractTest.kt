// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import helium314.keyboard.latin.common.Links
import helium314.keyboard.latin.common.ProductIdentity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrandingContractTest {
    @Test fun sourceAndUpstreamLinksStayDistinct() {
        assertEquals("https://github.com/Mohithash/HeliBoard", Links.GITHUB)
        assertEquals("https://github.com/HeliBorg/HeliBoard", Links.UPSTREAM_GITHUB)
        assertTrue(Links.LICENSE.startsWith(Links.GITHUB))
        assertTrue(Links.WIKI_URL.startsWith(Links.UPSTREAM_GITHUB))
    }

    @Test fun suggestedExportsUseVisibleProductNameWithoutChangingSchemas() {
        assertEquals("heliboard-plus-ai-config.json", ProductIdentity.AI_CONFIG_EXPORT_FILENAME)
        assertEquals("heliboard-plus-clipboard.json", ProductIdentity.CLIPBOARD_EXPORT_FILENAME)
    }
}
