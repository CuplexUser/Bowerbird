package se.cuplex.bowerbird.youtube.account

import org.junit.Assert.assertEquals
import org.junit.Test

class OAuthTokensTest {
    @Test
    fun `the PKCE challenge matches the example in the standard`() = assertEquals(
        "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
        OAuthTokens.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
    )
}
