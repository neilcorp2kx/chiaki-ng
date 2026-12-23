// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.cloud

import android.content.Context
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/** As high as it is wide, like the store's covers */
class SquareImageView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null): AppCompatImageView(context, attrs)
{
	override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(widthMeasureSpec, widthMeasureSpec)
}
