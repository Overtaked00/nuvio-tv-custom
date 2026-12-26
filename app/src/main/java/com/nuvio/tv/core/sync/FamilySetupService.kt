package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.util.canonicalizeAddonUrl
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.remote.supabase.SupabaseHomeCatalogSettingsBlob
import com.nuvio.tv.data.remote.supabase.SupabaseProfileSettingsBlob
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.iguani.family.FamilySetup
import io.github.jan.supabase.postgrest.Postgrest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/**
 * iGuani "Add family": copies this profile's add-ons, plugins, rows and settings to another account's first profile.
 * The other account is only reached with its own token; this TV stays signed in as its owner, and nothing is written
 * to the owner's account.
 */
@Singleton
class FamilySetupService @Inject constructor(
    private val authManager: AuthManager,
    private val postgrest: Postgrest,
    private val profileManager: ProfileManager,
    private val addonPreferences: AddonPreferences,
    private val pluginDataStore: PluginDataStore,
    private val collectionsDataStore: CollectionsDataStore,
    private val syncClientIdentity: SyncClientIdentity
) {
    enum class Outcome { COPIED, OWN_ACCOUNT, ALREADY_SET_UP }

    suspend fun copyTo(account: AuthManager.OtherAccount, replace: Boolean): Result<Outcome> = withContext(Dispatchers.IO) {
        try {
            val own = setOfNotNull(
                (authManager.authState.value as? AuthState.FullAccount)?.userId,
                authManager.getEffectiveUserId(fallbackToOwnIdOnFailure = false)
            )
            check(own.isNotEmpty()) { "Not signed in" }
            if (account.userId in own) return@withContext Result.success(Outcome.OWN_ACCOUNT)
            if (!replace && isSetUp(account)) return@withContext Result.success(Outcome.ALREADY_SET_UP)

            // Read everything first, so a failure here leaves the other account as it was.
            val addons = addons()
            check(addons.isNotEmpty()) { "No add-ons to copy" }
            val plugins = plugins()
            val collections = FamilySetup.collections(
                collectionsDataStore.exportCurrentProfileJson()?.takeIf { it.isNotBlank() }?.let(Json::parseToJsonElement)
                    ?: JsonArray(emptyList())
            )
            val home = postgrest.rpc("sync_pull_home_catalog_settings", ownParams(HOME_PLATFORM))
                .decodeList<SupabaseHomeCatalogSettingsBlob>().firstOrNull()?.settingsJson
            val settings = postgrest.rpc("sync_pull_profile_settings_blob", ownParams(SETTINGS_PLATFORM))
                .decodeList<SupabaseProfileSettingsBlob>().firstOrNull()?.settingsJson?.let(FamilySetup::settings)

            // Closing the window halfway must not leave their account half set up.
            withContext(NonCancellable) {
                push(account, "sync_push_addons") { put("p_addons", addons) }
                if (plugins.isNotEmpty()) push(account, "sync_push_plugins") { put("p_plugins", plugins) }
                push(account, "sync_push_collections") { put("p_collections_json", collections) }
                if (home != null) push(account, "sync_push_home_catalog_settings") {
                    put("p_settings_json", home)
                    put("p_platform", HOME_PLATFORM)
                }
                if (settings != null) push(account, "sync_push_profile_settings_blob") {
                    put("p_settings_json", settings)
                    put("p_platform", SETTINGS_PLATFORM)
                }
            }
            Result.success(Outcome.COPIED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Rows of their own, or more add-ons than the two every new account starts with. */
    private suspend fun isSetUp(account: AuthManager.OtherAccount): Boolean {
        val overview = Json.parseToJsonElement(authManager.rpcAs(account, "get_sync_overview", JsonObject(emptyMap()))).jsonObject
        fun count(of: String) = ((overview[of] as? JsonObject)?.get("$FIRST_PROFILE") as? JsonPrimitive)?.intOrNull ?: 0
        if (count("addons") > STARTING_ADDONS || count("plugins") > 0) return true
        val body = authManager.rpcAs(account, "sync_pull_collections", buildJsonObject { put("p_profile_id", FIRST_PROFILE) })
        val blob = Json.parseToJsonElement(body).jsonArray.firstOrNull()?.jsonObject
        return !(blob?.get("collections_json") as? JsonArray).isNullOrEmpty()
    }

    private suspend fun addons(): JsonArray {
        val names = addonPreferences.userSetNames.first()
        val enabled = addonPreferences.addonEnabledStates.first()
        val urls = addonPreferences.installedAddonUrls.first().filterNot(FamilySetup::isHistoryAddon)
        return buildJsonArray {
            urls.forEachIndexed { index, url ->
                val canonical = canonicalizeAddonUrl(url)
                addJsonObject {
                    put("url", url)
                    put("sort_order", index)
                    put("enabled", enabled[canonical] ?: true)
                    (names[canonical] ?: names[url])?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                }
            }
        }
    }

    private suspend fun plugins(): JsonArray = buildJsonArray {
        pluginDataStore.repositories.first().forEachIndexed { index, repo ->
            addJsonObject {
                put("url", repo.url)
                put("name", repo.name)
                put("enabled", repo.enabled)
                put("sort_order", index)
                put("repo_type", repo.type.name)
            }
        }
    }

    private fun ownParams(platform: String): JsonObject = buildJsonObject {
        put("p_profile_id", profileManager.activeProfileId.value)
        put("p_platform", platform)
    }

    private suspend fun push(account: AuthManager.OtherAccount, function: String, values: JsonObjectBuilder.() -> Unit) {
        authManager.rpcAs(account, function, buildJsonObject {
            put("p_profile_id", FIRST_PROFILE)
            values()
            putSyncOriginClientId(syncClientIdentity)
        })
    }

    private companion object {
        const val FIRST_PROFILE = 1
        const val STARTING_ADDONS = 2
        const val HOME_PLATFORM = "home_catalog_shared"
        const val SETTINGS_PLATFORM = "tv"
    }
}
