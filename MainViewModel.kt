package com.appforge.generated.notes

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = Room.databaseBuilder(
        application, AppDatabase::class.java, "app.db"
    ).build().dao()

    val query = MutableStateFlow("")

    @OptIn(ExperimentalCoroutinesApi::class)
    val items: Flow<List<Note>> = query.flatMapLatest { q ->
        if (q.isBlank()) dao.observeAll() else dao.search(q.trim())
    }

    var editing by mutableStateOf<Note?>(null)
        private set
    var title by mutableStateOf("")
        private set
    var body by mutableStateOf("")
        private set

    fun onQueryChange(value: String) { query.value = value }
    fun onTitleChange(value: String) { title = value }
    fun onBodyChange(value: String) { body = value }
    fun startCreate() {
        editing = Note(title = "")
        title = ""
        body = ""
    }

    fun startEdit(item: Note) {
        editing = item
        title = item.title
        body = item.body
    }

    fun cancelEdit() { editing = null }

    fun save() {
        val current = editing ?: return
        if (title.isBlank()) return
        viewModelScope.launch {
            val item = current.copy(
                title = title.trim(),
                body = body,
                updatedAt = System.currentTimeMillis(),
            )
            if (item.id == 0L) dao.insert(item) else dao.update(item)
            editing = null
        }
    }

    fun delete(item: Note) {
        viewModelScope.launch {
            dao.delete(item)
            if (editing?.id == item.id) editing = null
        }
    }
}
