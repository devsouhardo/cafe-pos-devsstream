package com.devsstream.cafepos.data.catalog

import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.HttpException
import com.devsstream.cafepos.domain.Catalog
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class RefreshResult {
    UPDATED,

    /** There was no reply. */
    OFFLINE,

    /** The server replied with an error. */
    SERVER_ERROR,
}

/**
 * The catalog for new selections. It works offline from the last good reply. Saved orders must not
 * read prices from here, because they keep their own copy. See decision D5.
 */
@Singleton
class CatalogRepository @Inject constructor(private val api: CafeApi, private val dao: CatalogDao) {

    private val refreshing = Mutex()

    /** The last catalog that loaded, or null when none ever has. */
    val catalog: Flow<Catalog?> = dao.observe().map { it?.catalog }

    /** Anything but [RefreshResult.UPDATED] leaves the saved catalog as it was. */
    suspend fun refresh(): RefreshResult =
        // One at a time, so a slow old reply cannot replace a newer one.
        refreshing.withLock {
            val reply = try {
                api.getCatalog()
            } catch (_: IOException) {
                return RefreshResult.OFFLINE
            } catch (_: HttpException) {
                return RefreshResult.SERVER_ERROR
            }
            dao.save(CatalogCache(reply.catalog))
            RefreshResult.UPDATED
        }
}
