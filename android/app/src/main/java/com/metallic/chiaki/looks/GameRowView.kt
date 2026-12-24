// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.looks

import android.content.Context
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/** The row of games. A controller always enters it at the chosen card: the nearest one would be chosen just by passing. */
class GameRowView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): RecyclerView(context, attrs)
{
	override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int)
	{
		val chosen = (adapter as? GameRailAdapter)?.chosen
		val card = if(hasFocus() || chosen == null) null else findViewHolderForAdapterPosition(chosen)?.itemView
		if(card != null)
			card.addFocusables(views, direction, focusableMode)
		else
			super.addFocusables(views, direction, focusableMode)
	}
}
