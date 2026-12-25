package org.umamo.format.moc3.encode

import org.umamo.format.moc3.moc.Section
import org.umamo.format.moc3.model.BlendShapeKeyform
import org.umamo.format.moc3.model.BlendShapeTarget
import org.umamo.format.moc3.model.Rgb
import org.umamo.format.moc3.model.RotationDeformer
import org.umamo.format.moc3.model.WarpDeformer

/**
 * Builds the shared color tables (MOC3 v4+, sections 105–113) and the per-form color-row
 * references into them (MOC3 v5+, sections 137–142).
 *
 * Rows are ordered as: offscreen keyforms (v6), base rows (deformers in unified order, then art
 * meshes), and blend-shape delta rows (excluding parts, which have no color rows).
 *
 * @param MocLoweringContext context The shared lowering state.
 * @return Map Section index → element-region bytes (empty when no color tables are written).
 * @see <a href="https://docs.umamo.org/format/MOC3.md">MOC3.md §5.6</a>
 */
internal fun colorSections(context: MocLoweringContext): Map<Int, ByteArray> {
	val doc = context.doc
	val sink = SectionSink(doc.version)

	// MOC3 §5.6 layout: v6 offscreen keyforms, then base rows (deformers, then art meshes), then
	// blend-shape color deltas (parts excluded).
	if (context.writesColorTables) {
		val multiplyRed = ArrayList<Float>()
		val multiplyGreen = ArrayList<Float>()
		val multiplyBlue = ArrayList<Float>()
		val screenRed = ArrayList<Float>()
		val screenGreen = ArrayList<Float>()
		val screenBlue = ArrayList<Float>()

		/**
		 * Appends a keyform's multiply and screen colors, defaulting to white and black.
		 *
		 * @param Rgb? multiplyColor Multiply color, or null for white.
		 * @param Rgb? screenColor   Screen color, or null for black.
		 */
		fun appendColors(multiplyColor: Rgb?, screenColor: Rgb?) {
			val multiply = multiplyColor ?: Rgb(1f, 1f, 1f)
			val screen = screenColor ?: Rgb(0f, 0f, 0f)
			multiplyRed.add(multiply.r)
			multiplyGreen.add(multiply.g)
			multiplyBlue.add(multiply.b)
			screenRed.add(screen.r)
			screenGreen.add(screen.g)
			screenBlue.add(screen.b)
		}

		/**
		 * Appends a blend-shape color delta row; unauthored channels default to zero rather than
		 * identity (MOC3 §5.6: delta rows are neutral-relative).
		 *
		 * @param Rgb? multiplyColor Multiply color delta, or null for zero.
		 * @param Rgb? screenColor   Screen color delta, or null for zero.
		 */
		fun appendDeltaColors(multiplyColor: Rgb?, screenColor: Rgb?) {
			appendColors(multiplyColor ?: Rgb(0f, 0f, 0f), screenColor ?: Rgb(0f, 0f, 0f))
		}

		// MOC3 v6: offscreen keyforms occupy the leading rows, shifting all subsequent bases.
		for (offscreen in doc.offscreens) {
			offscreen.keyforms.forEach { appendColors(it.multiplyColor, it.screenColor) }
		}

		// Sections 137-142 (MOC3 v5+): per-form row indices into the shared color pool, covering
		// base keyforms followed by that kind's blend-shape delta rows.  The runtime dereferences
		// these directly, so a short table reads past the pool bounds.
		val warpColorRefs = ArrayList<Int>()
		val rotationColorRefs = ArrayList<Int>()
		val meshColorRefs = ArrayList<Int>()
		val warpColorBase = ArrayList<Int>()
		val rotationColorBase = ArrayList<Int>()

		for (deformer in doc.deformers) {
			when (deformer) {
				is WarpDeformer -> {
					warpColorBase.add(multiplyRed.size)
					deformer.keyforms.forEach {
						warpColorRefs.add(multiplyRed.size)
						appendColors(it.multiplyColor, it.screenColor)
					}
				}

				is RotationDeformer -> {
					rotationColorBase.add(multiplyRed.size)
					deformer.keyforms.forEach {
						rotationColorRefs.add(multiplyRed.size)
						appendColors(it.multiplyColor, it.screenColor)
					}
				}
			}
		}

		val meshColorBase = ArrayList<Int>()

		for (mesh in doc.artMeshes) {
			meshColorBase.add(multiplyRed.size)
			mesh.keyforms.forEach {
				meshColorRefs.add(multiplyRed.size)
				appendColors(it.multiplyColor, it.screenColor)
			}
		}

		// MOC3 v4.2 bakes omit the blend delta region; preserve that omission when absent.
		if (context.hasBlendShapes && context.hasColorDeltaRows) {
			val blendLayout = context.blendLayout

			for (record in blendLayout.recordsInFileOrder) {
				if (record.target == BlendShapeTarget.PART) {
					continue
				}

				for (keyform in record.keyforms) {
					when (keyform) {
						is BlendShapeKeyform.Warp -> {
							warpColorRefs.add(multiplyRed.size)
							appendDeltaColors(keyform.form.multiplyColor, keyform.form.screenColor)
						}

						is BlendShapeKeyform.Mesh -> {
							meshColorRefs.add(multiplyRed.size)
							appendDeltaColors(keyform.form.multiplyColor, keyform.form.screenColor)
						}

						is BlendShapeKeyform.Rotation -> {
							rotationColorRefs.add(multiplyRed.size)
							appendDeltaColors(keyform.form.multiplyColor, keyform.form.screenColor)
						}

						// Parts have no color rows.
						is BlendShapeKeyform.Part -> {}
					}
				}
			}
		}

		// Must match CountInfo fields 23/24.
		check(multiplyRed.size == context.colorRowCount) {
			"color tables hold ${multiplyRed.size} rows but CountInfo 23/24 declare ${context.colorRowCount}"
		}

		// Each color row holds both multiply and screen values, so both row-ref tables share one list.
		sink.putInts(Section.WARP_FORM_MULTIPLY_ROW, warpColorRefs)
		sink.putInts(Section.WARP_FORM_SCREEN_ROW, warpColorRefs)
		sink.putInts(Section.ROTATION_FORM_MULTIPLY_ROW, rotationColorRefs)
		sink.putInts(Section.ROTATION_FORM_SCREEN_ROW, rotationColorRefs)
		sink.putInts(Section.ARTMESH_FORM_MULTIPLY_ROW, meshColorRefs)
		sink.putInts(Section.ARTMESH_FORM_SCREEN_ROW, meshColorRefs)
		sink.putInts(Section.WARP_COLOR_BASE, warpColorBase)
		sink.putInts(Section.ROTATION_COLOR_BASE, rotationColorBase)
		sink.putInts(Section.ARTMESH_COLOR_BASE, meshColorBase)
		sink.putFloats(Section.COLOR_MULTIPLY_R, multiplyRed)
		sink.putFloats(Section.COLOR_MULTIPLY_G, multiplyGreen)
		sink.putFloats(Section.COLOR_MULTIPLY_B, multiplyBlue)
		sink.putFloats(Section.COLOR_SCREEN_R, screenRed)
		sink.putFloats(Section.COLOR_SCREEN_G, screenGreen)
		sink.putFloats(Section.COLOR_SCREEN_B, screenBlue)
	}

	return sink.toMap()
}