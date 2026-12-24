package com.vibeplayer.ui.common

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * For a change of two things that belong together, such as a file's name and its history: leaving the screen must not
 * stop it halfway, as it stops what runs in the screen's own scope. Catch what can fail; nobody else does.
 */
internal val finishedWork = CoroutineScope(SupervisorJob() + Dispatchers.Main)
