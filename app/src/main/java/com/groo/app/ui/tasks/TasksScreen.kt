package com.groo.app.ui.tasks

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.groo.app.ui.components.GrooIcons
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.groo.app.data.tasks.Task
import com.groo.app.ui.components.EmptyState

@Composable
fun TasksScreen(
    activeTasks: List<Task>,
    completedTasks: List<Task>,
    isSearching: Boolean,
    isCompletedExpanded: Boolean,
    onToggleCompletedExpanded: () -> Unit,
    onToggleTaskCompletion: (Task) -> Unit,
    onEditTask: (Task) -> Unit,
    onDeleteTask: (Task) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (isSearching && activeTasks.isEmpty() && completedTasks.isEmpty()) {
        EmptyState(
            icon = GrooIcons.SearchOffRounded,
            title = stringResource(R.string.search_tasks_empty_title),
            modifier = modifier.fillMaxSize(),
            testTag = "tasks_search_empty_state",
        )
        return
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isCompletedExpanded) 0f else -90f,
        animationSpec = tween(durationMillis = 160),
        label = "completed_chevron_rotation",
    )

    val listState = rememberLazyListState()
    var hadActiveTasks by remember { mutableStateOf(activeTasks.isNotEmpty()) }
    LaunchedEffect(activeTasks.isNotEmpty()) {
        val hasActiveNow = activeTasks.isNotEmpty()
        if (!hadActiveTasks && hasActiveNow) {
            listState.scrollToItem(0)
        }
        hadActiveTasks = hasActiveNow
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("tasks_list"),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 6.dp,
            bottom = 96.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (activeTasks.isNotEmpty()) {
            items(
                items = activeTasks,
                key = { "active_${it.id}" },
                contentType = { "active_task" },
            ) { task ->
                TaskRow(
                    task = task,
                    onToggleComplete = { onToggleTaskCompletion(task) },
                    onEdit = { onEditTask(task) },
                    onDelete = { onDeleteTask(task) },
                )
            }
        }

        if (!isSearching || completedTasks.isNotEmpty()) {
            item(key = "completed_section_header", contentType = "section_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (activeTasks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onToggleCompletedExpanded)
                            .padding(horizontal = 4.dp, vertical = 8.dp)
                            .testTag("completed_section_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${stringResource(R.string.tasks_completed_header)} (${completedTasks.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Icon(
                            imageVector = GrooIcons.ExpandMoreRounded,
                            contentDescription = stringResource(R.string.cd_toggle_completed_section),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(20.dp)
                                .rotate(chevronRotation),
                        )
                    }
                }
            }

            if (isCompletedExpanded) {
                if (completedTasks.isEmpty()) {
                    item(key = "completed_section_empty", contentType = "completed_empty") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tasks_completed_empty_state"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = stringResource(R.string.tasks_completed_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                            )
                        }
                    }
                } else {
                    items(
                        items = completedTasks,
                        key = { "completed_${it.id}" },
                        contentType = { "completed_task" },
                    ) { task ->
                        TaskRow(
                            task = task,
                            onToggleComplete = { onToggleTaskCompletion(task) },
                            onEdit = { onEditTask(task) },
                            onDelete = { onDeleteTask(task) },
                        )
                    }
                }
            }
        }
    }
}
