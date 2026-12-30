package org.umamo.ui.app

import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.IOException
import org.jetbrains.compose.resources.getString
import org.umamo.edit.NoticePlacement
import org.umamo.format.FileKind
import org.umamo.format.png.PngCodec
import org.umamo.render.puppet.canvasBoundsOf
import org.umamo.storage.UmamoLog
import org.umamo.storage.writeReplacing
import org.umamo.ui.document.DocumentFile
import org.umamo.ui.document.ImageExportSessionOptions
import org.umamo.ui.resources.Res
import org.umamo.ui.resources.alert_export_failed
import org.umamo.ui.resources.export_image_failed_memory
import org.umamo.ui.resources.export_image_failed_renderer
import org.umamo.ui.resources.export_options_image_no_canvas
import org.umamo.ui.resources.export_options_image_no_viewport
import org.umamo.ui.resources.export_options_image_nothing_visible
import org.umamo.ui.resources.export_options_image_too_large
import org.umamo.ui.viewport.AreaOverlays
import org.umamo.ui.viewport.ImageExportOptions
import org.umamo.ui.viewport.ImageFrameResult
import org.umamo.ui.viewport.MAX_IMAGE_EDGE
import org.umamo.ui.viewport.frameBackdrop
import org.umamo.ui.viewport.resolveImageFrame
import org.umamo.ui.workspace.AlertRequest
import org.umamo.ui.workspace.export.ExportOptionsRequest

/**
 * Handles Export Image for a single open document: opens the options dialog, prompts for a destination, renders
 * through the viewport renderer, and writes the PNG.  Does not modify the document's dirty state.
 *
 * @property EditorAppServices         services       The app's shared collaborators.
 * @property OpenPuppet                puppet         The open puppet document with its session.
 * @property DocumentFile?             file           Where the document saves, which names the image.
 * @property DocumentViewportSlot      viewport       Where the document's render service is while it lives.
 * @property ImageExportSessionOptions sessionOptions The dialog's session memory, which outlives this controller.
 */
internal class ImageExportController(
	private val services: EditorAppServices,
	private val puppet: OpenPuppet,
	private val file: DocumentFile?,
	private val viewport: DocumentViewportSlot,
	private val sessionOptions: ImageExportSessionOptions,
) {
	/**
	 * Opens the Export Image dialog seeded with the current view, canvas, and visible content bounds.
	 *
	 * @param String? viewportAreaId The 2D viewport area the View region frames, or null for none.
	 */
	fun exportImage(viewportAreaId: String?) {
		val service = viewport.service ?: return
		services.commandRegistry.invoke(
			"document.exportOptions",
			ExportOptionsRequest.Image(
				initial = sessionOptions.dialogOptions(),
				viewFrame = viewportAreaId?.let { areaId -> service.areaView(areaId) },
				canvasBounds = canvasBoundsOf(puppet.session.model.value),
				contentBounds = service.visibleContentBounds(),
				onConfirm = { options, remembered ->
					sessionOptions.recordConfirmed(remembered)
					services.scope.launch { export(options, viewportAreaId) }
				},
			),
		)
	}

	/**
	 * Prompts for an output file, renders the frame, encodes it as PNG, and writes it to disk.  The frame is
	 * resolved after the picker closes so the capture reflects the current viewport state.
	 *
	 * @param ImageExportOptions options        The confirmed options.
	 * @param String?            viewportAreaId The 2D viewport area the View region frames, or null for none.
	 */
	private suspend fun export(options: ImageExportOptions, viewportAreaId: String?) {
		val destination = services.filePicker.saveFile(file?.exportBaseName ?: services.untitledName(), FileKind.Png.extension) ?: return
		val service = viewport.service

		if (service == null) {
			alert(destination, getString(Res.string.export_image_failed_renderer))

			return
		}

		val framing =
			resolveImageFrame(
				options.region,
				options.scalePercent / 100f,
				viewportAreaId?.let { areaId -> service.areaView(areaId) },
				canvasBoundsOf(puppet.session.model.value),
				service.visibleContentBounds(),
			)
		val frame =
			when (framing) {
				is ImageFrameResult.Framed -> {
					framing.frame
				}

				ImageFrameResult.NoViewport -> {
					return alert(destination, getString(Res.string.export_options_image_no_viewport))
				}

				ImageFrameResult.NoCanvas -> {
					return alert(destination, getString(Res.string.export_options_image_no_canvas))
				}

				ImageFrameResult.NothingVisible -> {
					return alert(destination, getString(Res.string.export_options_image_nothing_visible))
				}

				is ImageFrameResult.TooLarge -> {
					return alert(destination, getString(Res.string.export_options_image_too_large, framing.width, framing.height, MAX_IMAGE_EDGE))
				}
			}
		puppet.session.emitNotice("notice.document.exportingImage", NoticePlacement.StatusBar)
		val bytes =
			try {
				// Match the source viewport's grid and axis overlays, falling back to defaults when none is active.
				val overlays = viewportAreaId?.let { areaId -> service.areaOverlays(areaId) } ?: AreaOverlays.Default
				val image = service.renderImage(frame, options.frameBackdrop(), overlays)

				if (image == null) {
					alert(destination, getString(Res.string.export_image_failed_renderer))

					return
				}

				withContext(Dispatchers.Default) { PngCodec.write(image) }
			} catch (failure: OutOfMemoryError) {
				// Rendering and PNG encoding can allocate up to ~1 GB each at the edge limit; fail the export, not the editor.
				UmamoLog.error("export image: ran out of memory at ${frame.width}x${frame.height}", failure)
				alert(destination, getString(Res.string.export_image_failed_memory, frame.width, frame.height))

				return
			}

		try {
			// Keep the write non-cancellable so tearing down composition cannot leave a truncated file.
			withContext(NonCancellable) { destination.writeReplacing(bytes) }
		} catch (failure: IOException) {
			UmamoLog.error("export image: could not write ${destination.name}", failure)
			alert(destination, failure.message ?: destination.name)

			return
		}

		UmamoLog.info("exported image ${destination.absolutePath()} (${frame.width}x${frame.height})")
		puppet.session.emitNotice("notice.document.exportedImage", NoticePlacement.StatusBar, listOf(destination.name))
	}

	/**
	 * Tells the rigger the image was not exported, and why.
	 *
	 * @param PlatformFile destination The file that was not written.
	 * @param String       reason      The already-localized reason.
	 */
	private fun alert(destination: PlatformFile, reason: String) {
		UmamoLog.warn("export image: ${destination.name} not written: $reason")
		services.commandRegistry.invoke("document.alert", AlertRequest(Res.string.alert_export_failed, listOf(destination.name, reason)))
	}
}