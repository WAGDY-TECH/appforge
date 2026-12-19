package com.appforge.ui.builds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appforge.domain.BuildRecord
import com.appforge.domain.ProjectRepository
import com.appforge.ui.projects.buildStatusAr
import com.appforge.ui.projects.formatDate
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@HiltViewModel
class BuildsViewModel @Inject constructor(repo: ProjectRepository) : ViewModel() {
    val builds: StateFlow<List<BuildRecord>> = repo.observeBuilds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun BuildsScreen(vm: BuildsViewModel = hiltViewModel()) {
    val builds by vm.builds.collectAsState()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("بناءاتي", style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold)
        if (builds.isEmpty()) {
            Text("لا بناءات بعد. افتح مشروعًا واضغط «ابنِ التطبيق» من تبويب البناء.",
                modifier = Modifier.padding(top = 16.dp))
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(builds, key = { it.id }) { build ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("مشروع ${build.projectId} · إصدار ${build.specVersion} · " +
                                buildStatusAr(build.status), fontWeight = FontWeight.SemiBold)
                            Text(formatDate(build.createdAt),
                                style = MaterialTheme.typography.bodySmall)
                            build.message?.let { Text(it) }
                            build.downloadUrl?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
