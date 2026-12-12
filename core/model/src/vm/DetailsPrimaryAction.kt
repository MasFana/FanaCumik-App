package com.masfana.fanacumik.vm

import androidx.compose.runtime.Immutable
import com.masfana.fanacumik.data.Chapter

@Immutable
data class DetailsPrimaryAction(
    val label: String,
    val chapter: Chapter,
    val isReread: Boolean,
)
