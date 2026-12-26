package com.nuvio.tv.core.catalog

import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * iGuani: a second opinion for every film and show search. TMDB wants the words nearly right ("forest gump" finds
 * nothing); Cinemeta forgives typos, punctuation and nicknames, and puts the well-known title first.
 */
@Singleton
class SearchBackup @Inject constructor(private val addonApi: AddonApi) : BuiltInCatalogProvider {

    override val addons: Flow<List<Addon>> = flowOf(emptyList())

    override fun handles(baseUrl: String?): Boolean = baseUrl == BASE_URL

    override fun ownsAddon(addonId: String?): Boolean = addonId == ADDON_ID

    override suspend fun catalog(
        addonBaseUrl: String,
        addonId: String,
        addonName: String,
        catalogId: String,
        catalogName: String,
        type: String,
        skip: Int,
        extraArgs: Map<String, String>,
        posterPattern: String
    ): CatalogRow = CatalogRow(
        addonId = addonId,
        addonName = addonName,
        addonBaseUrl = addonBaseUrl,
        catalogId = catalogId,
        catalogName = catalogName,
        type = ContentType.fromString(type),
        rawType = type,
        items = titles(extraArgs["search"].orEmpty(), ContentType.fromString(type)),
        hasMore = false
    )

    suspend fun titles(query: String, type: ContentType): List<MetaPreview> {
        val words = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val response = addonApi.getCatalog("$CINEMETA/catalog/${type.toApiString()}/top/search=$words.json")
        val metas = response.body()?.metas ?: error("Cinemeta search: ${response.code()}")
        return metas.mapNotNull { meta ->
            val id = meta?.id?.takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            val name = meta.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            MetaPreview(
                id = id, type = type, name = name, poster = meta.poster, posterShape = PosterShape.POSTER,
                background = meta.background, logo = null, description = meta.description,
                releaseInfo = meta.releaseInfo, imdbRating = meta.imdbRating?.toFloatOrNull(), genres = emptyList()
            )
        }
    }

    companion object {
        const val ADDON_ID = BuiltInCatalogs.ADDON_ID_PREFIX + "search-backup"
        const val BASE_URL = BuiltInCatalogs.BASE_PREFIX + "search-backup"
        private const val CINEMETA = "https://v3-cinemeta.strem.io"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SearchBackupModule {
    @Binds
    @IntoSet
    abstract fun provider(backup: SearchBackup): BuiltInCatalogProvider
}
