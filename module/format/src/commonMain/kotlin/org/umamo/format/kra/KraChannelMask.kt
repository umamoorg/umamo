package org.umamo.format.kra

import org.umamo.format.art.ChannelMask

/*
 * channelflags -> ChannelMask mapping, kept in commonMain because KraReader stays in jvmAndroidMain
 * for its JDOM/SAX XML parser.
 */

/**
 * Builds the neutral per-channel mask from Krita's channelflags attribute.
 *
 * '0' disables a channel and any other character (or an omitted index) enables it.  RGB order is
 * B, G, R, A; GRAYA order is Gray, A (expanding Gray onto R, G, and B).  A disabled alpha means
 * Krita's "Inherit Alpha", which approximates PSD clipping to the composite below in the group.
 *
 * @param String?        channelFlags The layer's channelflags attribute (null/empty means all enabled).
 * @param KraPixelFormat format       The resolved pixel format (gives channel family and order).
 * @return ChannelMask The enabled state of the output red, green, blue, and alpha channels.
 */
internal fun channelMaskFrom(channelFlags: String?, format: KraPixelFormat): ChannelMask {
	// KRA: kis_kra_utils.cpp stringToFlags ('0' disables, default enabled); channel order from the
	// color space addChannel sequence (RgbU8ColorSpace.cpp / GrayU8ColorSpace.cpp).
	if (channelFlags.isNullOrEmpty()) {
		return ChannelMask.ALL
	}

	/**
	 * Returns whether the channel at [channelIndex] is enabled; out-of-range indices default to true.
	 *
	 * @param Int channelIndex The channel's position in the flags.
	 * @return Boolean True unless the channel's flag is `0`.
	 */
	fun channelEnabled(channelIndex: Int): Boolean =
		channelIndex !in channelFlags.indices || channelFlags[channelIndex] != '0'

	return if (format.isRgb) {
		ChannelMask(red = channelEnabled(2), green = channelEnabled(1), blue = channelEnabled(0), alpha = channelEnabled(3))
	} else {
		val grayEnabled = channelEnabled(0)
		ChannelMask(red = grayEnabled, green = grayEnabled, blue = grayEnabled, alpha = channelEnabled(1))
	}
}