package org.umamo.editor.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import org.umamo.ui.theme.LocalUmamoColors
import java.awt.Window

/*
 * Tints the Windows 11 title bar (DWMWA_CAPTION_COLOR) from [LocalUmamoColors]; no-op elsewhere.
 */

/** Win32 `DWMWA_CAPTION_COLOR` (dwmapi.h, Windows 11 build 22000+). */
private const val DWMWA_CAPTION_COLOR = 35

/** The dwmapi.dll binding, resolved on first use.  Only ever forced on Windows. */
private val dwmapi: Dwmapi by lazy { Native.load("dwmapi", Dwmapi::class.java) }

/** Minimal JNA binding to `dwmapi.dll`, touched only on Windows. */
private interface Dwmapi : Library {
	/**
	 * Win32: DwmSetWindowAttribute.  Sets a Desktop Window Manager attribute on a window.
	 *
	 * pvAttribute is passed by reference; for DWMWA_CAPTION_COLOR it points at a single COLORREF (DWORD),
	 * so [value] is an int-by-reference and [valueSize] is 4.
	 *
	 * @param Pointer        windowHandle The target window's HWND.
	 * @param Int            attribute    The DWMWA_* attribute identifier.
	 * @param IntByReference value        Pointer to the attribute value (a COLORREF here).
	 * @param Int            valueSize    Size of the value in bytes.
	 * @return Int The HRESULT; 0 (S_OK) on success.
	 * @note PascalCase is mandatory: JNA's interface mapper binds this method to the dwmapi.dll export of
	 *       the same name, so it must match the Win32 symbol verbatim - hence the naming-rule suppression.
	 */
	@Suppress("ktlint:standard:function-naming")
	fun DwmSetWindowAttribute(windowHandle: Pointer, attribute: Int, value: IntByReference, valueSize: Int): Int
}

/**
 * Converts a Compose [Color] to a Win32 COLORREF.
 *
 * Win32 COLORREF packs the channels as 0x00BBGGRR (blue high, red low, top byte zero) - the reverse of
 * ARGB's byte order - so the red and blue channels are swapped relative to [toArgb].
 *
 * @return Int The COLORREF for this color.
 */
private fun Color.toColorRef(): Int {
	val argb = toArgb()
	val red = (argb shr 16) and 0xFF
	val green = (argb shr 8) and 0xFF
	val blue = argb and 0xFF

	return (blue shl 16) or (green shl 8) or red
}

/**
 * Sets the Windows title-bar caption color to [color] via the Desktop Window Manager, degrading to the
 * system default caption wherever that cannot apply rather than throwing.
 *
 * @param Window window The window whose caption to tint.
 * @param Color  color  The desired caption fill color.
 */
private fun setWindowsCaptionColor(window: Window, color: Color) {
	// Gate on the OS before touching the JNA binding, so dwmapi.dll is only ever loaded on Windows.
	if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
		return
	}

	if (!window.isDisplayable) {
		return
	}

	val windowHandle = Native.getWindowPointer(window) ?: return
	// HRESULT is ignored: a non-zero result (e.g. Windows 10, which lacks this attribute) just means the
	// caption keeps its system color.
	dwmapi.DwmSetWindowAttribute(windowHandle, DWMWA_CAPTION_COLOR, IntByReference(color.toColorRef()), Int.SIZE_BYTES)
}

/**
 * Tints [window]'s title bar to the theme's window background (Windows 11 only; no-op elsewhere).
 *
 * @param Window window The host window whose caption to tint.
 */
@Composable
fun WindowsTitleBarTint(window: Window) {
	val captionColor = LocalUmamoColors.current.windowBackground
	LaunchedEffect(window, captionColor) {
		setWindowsCaptionColor(window, captionColor)
	}
}