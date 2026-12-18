package it.grg.flighttimeapp.crewjobs

import androidx.activity.ComponentActivity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import it.grg.flighttimeapp.R

/**
 * Small view builders shared by the Crew Jobs screens, in the app's iOS-like style
 * (same colours and row backgrounds as Salary and Crew Layover).
 */
object CrewJobsUi {

    fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun color(ctx: Context, res: Int): Int = ContextCompat.getColor(ctx, res)

    /** Builds the standard screen (back button, title, scrolling column) and returns the column. */
    fun screen(activity: ComponentActivity, title: String, action: View? = null): LinearLayout {
        val ctx = activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(ctx, R.color.iosBackground))
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 12), dp(ctx, 4))
        }
        val back = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_back)
            imageTintList = ColorStateList.valueOf(color(ctx, R.color.iosText))
            background = null
            contentDescription = ctx.getString(R.string.training_back_button)
            setOnClickListener { activity.onBackPressedDispatcher.onBackPressed() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)))
        val titleView = TextView(ctx).apply {
            text = title
            setTextColor(color(ctx, R.color.iosText))
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        header.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null) header.addView(action)
        root.addView(header)

        val scroll = ScrollView(ctx).apply { isFillViewport = true }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 16), dp(ctx, 4), dp(ctx, 16), dp(ctx, 32))
        }
        scroll.addView(column)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        activity.setContentView(root)
        // The app adds the top inset globally; add the bottom one so the last row stays visible.
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()).bottom
            v.setPadding(0, 0, 0, bottom)
            insets
        }
        return column
    }

    fun headerAction(ctx: Context, text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(color(ctx, R.color.iosBlue))
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 4), dp(ctx, 8))
        setOnClickListener { onClick() }
    }

    fun sectionTitle(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text.uppercase()
        setTextColor(color(ctx, R.color.iosHint))
        textSize = 12f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(ctx, 4), dp(ctx, 18), dp(ctx, 4), dp(ctx, 6))
    }

    fun caption(ctx: Context, text: String, size: Float = 13f): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(color(ctx, R.color.iosHint))
        textSize = size
        setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
    }

    fun body(ctx: Context, text: String, size: Float = 15f, bold: Boolean = false): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(color(ctx, R.color.iosText))
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    /** A rounded card that groups rows. */
    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_ios_row_12)
        setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** Tappable row with a title, optional subtitle and a chevron. */
    fun navRow(ctx: Context, title: String, subtitle: String? = null, onClick: () -> Unit): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 48)
            setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
            isClickable = true
            isFocusable = true
            val tv = TypedValue()
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            setOnClickListener { onClick() }
        }
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(body(ctx, title))
        if (!subtitle.isNullOrBlank()) texts.addView(caption(ctx, subtitle, 12f).apply { setPadding(0, dp(ctx, 2), 0, 0) })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_chevron_right)
            imageTintList = ColorStateList.valueOf(color(ctx, R.color.iosChevron))
        }, LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20)))
        return row
    }

    fun divider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(color(ctx, R.color.iosCardStroke))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
    }

    fun field(ctx: Context, hint: String, value: String = "", inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES): EditText =
        EditText(ctx).apply {
            this.hint = hint
            setText(value)
            this.inputType = inputType
            setBackgroundResource(R.drawable.bg_ios_field)
            setTextColor(color(ctx, R.color.iosText))
            setHintTextColor(color(ctx, R.color.iosHint))
            textSize = 15f
        }

    fun labelledField(ctx: Context, label: String, field: EditText): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(ctx, 6), 0, dp(ctx, 4))
        addView(caption(ctx, label, 12f).apply { setPadding(dp(ctx, 2), 0, 0, dp(ctx, 3)) })
        addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun primaryButton(ctx: Context, text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(color(ctx, R.color.white))
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setBackgroundResource(R.drawable.bg_ios_btn_blue)
        setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(ctx, 10)
        }
        setOnClickListener { onClick() }
    }

    fun secondaryButton(ctx: Context, text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        setTextColor(color(ctx, R.color.iosBlue))
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setBackgroundResource(R.drawable.bg_ios_btn_outline_blue)
        setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(ctx, 10)
        }
        setOnClickListener { onClick() }
    }

    /** Small «+» text button used under editable lists. */
    fun plusButton(ctx: Context, text: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        this.text = "+  $text"
        setTextColor(color(ctx, R.color.iosBlue))
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(ctx, 4), dp(ctx, 10), dp(ctx, 4), dp(ctx, 10))
        setOnClickListener { onClick() }
    }

    fun deleteButton(ctx: Context, onClick: () -> Unit): ImageButton = ImageButton(ctx).apply {
        setImageResource(R.drawable.ic_delete)
        imageTintList = ColorStateList.valueOf(color(ctx, R.color.iosRed))
        background = null
        contentDescription = ctx.getString(R.string.delete)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 40))
    }

    fun spacer(ctx: Context, h: Int): View = FrameLayout(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, h))
    }
}
