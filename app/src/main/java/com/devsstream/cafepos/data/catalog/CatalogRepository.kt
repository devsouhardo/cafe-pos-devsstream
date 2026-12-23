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

/**
 * The catalog for new selections. It works offline from the last good reply. Saved orders must not
 * read prices from here, because they keep their own copy. See decision D5.
 */
@Singleton
class CatalogRepository @Inject constructor(private val api: CafeApi, private val dao: CatalogDao) {

    private val refreshing = Mutex()

    /** The last catalog that loaded, or null when none ever has. */
    val catalog: Flow<Catalog?> = dao.observe().map { it?.catalog }

    /** Returns false when the call failed, which leaves the saved catalog as it was. */
    suspend fun refresh(): Boolean =
        // One at a time, so a slow old reply cannot replace a newer one.
        refreshing.withLock {
            val reply = try {
                api.getCatalog()
            } catch (_: IOException) {
                return false
            } catch (_: HttpException) {
                return false
            }
            dao.save(CatalogCache(reply.catalog))
            true
        }
}
