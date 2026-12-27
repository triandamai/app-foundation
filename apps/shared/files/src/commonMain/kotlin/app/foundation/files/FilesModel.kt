@file:OptIn(ExperimentalUuidApi::class)

package app.foundation.files

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.file_transfers.TransferList
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Something to tell someone about the files. */
sealed interface FilesNews {
    data class Removed(val id: String) : FilesNews
    data class Failed(val key: String) : FilesNews
}

/**
 * The files of one record. The SDK copies, sends and fetches them. This only passes on what someone does.
 *
 * @param feature of the record, such as `notes`.
 */
class FilesModel(
    private val driver: Driver,
    private val workspace: CurrentWorkspace,
    private val feature: String,
    private val ownerId: String,
) : ViewModel() {
    val photosApart = driver.files.photosApart

    // The list only fails for a moment, such as while the workspaces are still loading.
    val list: StateFlow<TransferList> = flow {
        emitAll(driver.fileTransfers.watchList(workspaceId(), ownerId).mapNotNull { it.answer })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransferList())

    private val latest = MutableStateFlow<FilesNews?>(null)
    val news: StateFlow<FilesNews?> = latest.asStateFlow()

    private var choosing = false
    private val opening = mutableSetOf<String>()

    /** Lets someone choose files and adds them. One that can't be added doesn't stop the others. */
    fun add(photos: Boolean) {
        if (choosing) return
        choosing = true
        attempt {
            val chosen = try {
                driver.files.choose(photos)
            } finally {
                choosing = false
            }
            for (file in chosen) {
                attempt {
                    // Before it's copied, which takes long for a very large one.
                    if (file.size > list.value.largest_file) throw Refused("file_too_large")
                    val id = Uuid.generateV7().toString()
                    driver.fileTransfers.add(id, workspaceId(), feature, ownerId, file.path(), file.name, file.type, take = file.isCopy)
                }.join()
            }
        }
    }

    fun open(id: String) {
        if (!opening.add(id)) return
        attempt {
            try {
                val file = driver.fileTransfers.open(id)
                driver.files.show(file.path, file.type)
            } finally {
                opening -= id
            }
        }
    }

    fun retry(id: String) {
        attempt { driver.fileTransfers.retry(id) }
    }

    fun remove(id: String) {
        attempt {
            val failed = list.value.items.any { it.stored?.id == id && it.problem.isNotEmpty() }
            driver.fileTransfers.remove(id)
            // One that never arrived is gone for good.
            if (!failed) latest.value = FilesNews.Removed(id)
        }
    }

    fun undoRemove(id: String) {
        attempt { driver.fileTransfers.restore(id) }
    }

    fun forgetNews() {
        latest.value = null
    }

    suspend fun picture(path: String): ByteArray? = driver.files.read(path)

    private suspend fun workspaceId() = workspace.current.filterNotNull().first().id

    private fun attempt(work: suspend () -> Unit) = viewModelScope.launch {
        try {
            work()
        } catch (refused: Refused) {
            latest.value = FilesNews.Failed(refused.key)
        }
    }
}
