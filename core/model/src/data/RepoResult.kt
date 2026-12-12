package com.masfana.fanacumik.data

data class RepoResult<T>(
    val value: T,
    val isStaleSavedData: Boolean = false,
)
