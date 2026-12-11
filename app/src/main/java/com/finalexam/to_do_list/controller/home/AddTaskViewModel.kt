package com.finalexam.to_do_list.controller.home

import androidx.lifecycle.ViewModel
import com.finalexam.to_do_list.model.repository.ReminderTimeElapsed
import com.finalexam.to_do_list.model.repository.businessCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Retains the in-flight write across rotations; never submits the same form twice. */
class AddTaskViewModel : ViewModel() {
    enum class SaveState { IDLE, SAVING, SAVED, ERROR, ELAPSED_REMINDER, VERIFICATION_REQUIRED }
    private val mutableState = MutableStateFlow(SaveState.IDLE)
    val state = mutableState.asStateFlow()
    fun save(write: ((Result<Unit>) -> Unit) -> Unit) {
        if (mutableState.value == SaveState.SAVING || mutableState.value == SaveState.SAVED) return
        mutableState.value = SaveState.SAVING
        write { result ->
            mutableState.value = when {
                result.isSuccess -> SaveState.SAVED
                result.exceptionOrNull() is ReminderTimeElapsed -> SaveState.ELAPSED_REMINDER
                result.exceptionOrNull()?.businessCode() == "EMAIL_NOT_VERIFIED" -> SaveState.VERIFICATION_REQUIRED
                else -> SaveState.ERROR
            }
        }
    }

    fun consumeVerificationRequest() {
        if (mutableState.value == SaveState.VERIFICATION_REQUIRED) mutableState.value = SaveState.IDLE
    }
}
