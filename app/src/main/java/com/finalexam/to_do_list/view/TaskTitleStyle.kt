package com.finalexam.to_do_list.view

import android.graphics.Paint
import android.widget.TextView

internal fun TextView.setCompletedTitleStyle(done: Boolean) {
    val strikethrough = Paint.STRIKE_THRU_TEXT_FLAG
    paintFlags = if (done) paintFlags or strikethrough else paintFlags and strikethrough.inv()
}
