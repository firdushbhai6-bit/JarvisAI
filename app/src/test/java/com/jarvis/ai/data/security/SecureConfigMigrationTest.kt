package com.jarvis.ai.data.security

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round 2 FIX 4: legacy plaintext -> encrypted API-key migration planner.
 * SecureConfigStore itself needs Android Keystore (instrumented-only), so
 * the safety-critical *decisions* are factored into the pure
 * [SecureConfigStore.planLegacyMigration] and verified here:
 *  - successful migration only wipes legacy after a verified durable copy;
 *  - interrupted/failed writes KEEP the legacy file (recovery copy);
 *  - a valid encrypted key is never overwritten by a legacy value.
 */
class SecureConfigMigrationTest {

    @Test
    fun `successful verified migration copies then wipes legacy`() {
        assertEquals(
            LegacyMigrationAction.COPY_AND_WIPE,
            SecureConfigStore.planLegacyMigration(
                legacyKey = "AIza-valid-key",
                encryptedKey = null,
                encryptedWriteVerified = true
            )
        )
    }

    @Test
    fun `interrupted migration keeps legacy plaintext for recovery`() {
        // Process died (or commit/read-back failed) before verification:
        // the legacy file must NOT be wiped — it is the only copy left.
        assertEquals(
            LegacyMigrationAction.KEEP_LEGACY,
            SecureConfigStore.planLegacyMigration(
                legacyKey = "AIza-valid-key",
                encryptedKey = null,
                encryptedWriteVerified = false
            )
        )
    }

    @Test
    fun `failed encryption keeps legacy untouched`() {
        // Encrypted init failed entirely (fail-closed in-memory mode):
        // migration never runs and the planner state that corresponds to
        // "no verified encrypted copy" must preserve the legacy key.
        assertEquals(
            LegacyMigrationAction.KEEP_LEGACY,
            SecureConfigStore.planLegacyMigration(
                legacyKey = "AIza-valid-key",
                encryptedKey = null,
                encryptedWriteVerified = false
            )
        )
        // Blank/whitespace legacy values carry no secret worth copying:
        assertEquals(
            LegacyMigrationAction.WIPE_LEGACY,
            SecureConfigStore.planLegacyMigration(
                legacyKey = "   ",
                encryptedKey = null,
                encryptedWriteVerified = false
            )
        )
    }

    @Test
    fun `existing valid encrypted key is preserved and never overwritten`() {
        // Even if a stale legacy key exists and a copy was "verified" in a
        // race, the valid encrypted key wins and legacy plaintext is wiped.
        assertEquals(
            LegacyMigrationAction.WIPE_LEGACY,
            SecureConfigStore.planLegacyMigration(
                legacyKey = "AIza-stale-legacy",
                encryptedKey = "AIza-current-valid",
                encryptedWriteVerified = true
            )
        )
        assertEquals(
            LegacyMigrationAction.WIPE_LEGACY,
            SecureConfigStore.planLegacyMigration(
                legacyKey = "AIza-stale-legacy",
                encryptedKey = "AIza-current-valid",
                encryptedWriteVerified = false
            )
        )
    }

    @Test
    fun `no keys anywhere still cleans legacy settings file`() {
        assertEquals(
            LegacyMigrationAction.WIPE_LEGACY,
            SecureConfigStore.planLegacyMigration(
                legacyKey = null,
                encryptedKey = null,
                encryptedWriteVerified = false
            )
        )
    }
}
