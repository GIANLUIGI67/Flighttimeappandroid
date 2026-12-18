package it.grg.flighttimeapp.salary

import android.text.InputFilter
import android.widget.EditText

/**
 * Salary route and place fields are always in capital letters (founder 18/12/2026,
 * CREW_JOBS_SPEC.md §1): the keyboard opens in capitals and typed or pasted text is
 * stored upper case. Call before setText so existing values are shown upper case too.
 */
object SalaryCaps {
    fun apply(field: EditText) {
        val existing = field.filters ?: emptyArray()
        if (existing.none { it is InputFilter.AllCaps }) {
            field.filters = existing + InputFilter.AllCaps()
        }
    }
}
