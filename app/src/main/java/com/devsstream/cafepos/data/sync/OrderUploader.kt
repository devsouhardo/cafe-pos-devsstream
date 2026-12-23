package com.devsstream.cafepos.data.sync

import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.HttpException
import com.devsstream.cafepos.data.order.OrderDao
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.toRequest
import com.devsstream.cafepos.domain.OrderStatus
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class UploadResult {
    /** Nothing is waiting. Orders that are FAILED do not count. */
    QUEUE_EMPTY,

    /** An upload failed before any other succeeded. */
    FAILED,

    /** At least one order was uploaded before an upload failed. */
    FAILED_AFTER_PROGRESS,
}

/** Sends paid orders one at a time, oldest first. Decision D2 has the queue rules, C3 the lost reply. */
@Singleton
class OrderUploader @Inject constructor(private val api: CafeApi, private val dao: OrderDao) {

    private val uploading = Mutex()

    /** Stops at the first failure, unless that was the order's last try: then the next one goes. */
    suspend fun uploadPending(): UploadResult = uploading.withLock { uploadUntilFailure() }

    private suspend fun uploadUntilFailure(): UploadResult {
        var progress = false
        while (true) {
            val next = dao.findNextUpload() ?: return UploadResult.QUEUE_EMPTY
            val order = next.order
            val reply = try {
                api.postOrder(next.toRequest())
            } catch (_: IOException) {
                null
            } catch (_: HttpException) {
                null
            }
            if (reply != null) {
                // A duplicate is a success too: the server has had this order since an earlier try.
                dao.update(order.copy(status = OrderStatus.SYNCED, serverOrderNo = reply.serverOrderNo))
                progress = true
            } else {
                val failed = order.withUploadFailure()
                dao.update(failed)
                if (failed.status != OrderStatus.FAILED) {
                    return if (progress) UploadResult.FAILED_AFTER_PROGRESS else UploadResult.FAILED
                }
            }
        }
    }

    private fun OrderEntity.withUploadFailure(): OrderEntity {
        val failures = uploadFailures + 1
        return copy(
            uploadFailures = failures,
            status = if (failures >= MAX_FAILURES) OrderStatus.FAILED else status,
        )
    }

    private companion object {
        const val MAX_FAILURES = 5
    }
}
