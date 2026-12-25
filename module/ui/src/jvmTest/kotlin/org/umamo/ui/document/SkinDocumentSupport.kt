package org.umamo.ui.document

import org.umamo.interop.moc3.Moc3Sidecars
import org.umamo.runtime.model.Drawable
import org.umamo.runtime.model.DrawableId
import org.umamo.runtime.model.DrawableMesh
import org.umamo.runtime.model.PuppetModel
import kotlin.test.assertIs

/*
 * What the tests of skinned documents share: reading a CMO3 or a MOC3 through the app's loaders, picking out the skinned
 * drawables, and putting a session's puppet in the shape a file gives one back in, so the two compare.
 */

/**
 * A CMO3's bytes read into a document through the app's loader.
 *
 * @param ByteArray bytes The file.
 * @param String    name  Its name.
 * @return Cmo3Document The document.
 */
internal fun loadCmo3(bytes: ByteArray, name: String): Cmo3Document = assertIs<Cmo3Document>(assertIs<DocumentLoad.Loaded>(loadDocument(bytes, name, "/rigs/$name")).document)

/**
 * A written MOC3 family read into a document through the app's loader.
 *
 * @param Moc3Sidecars.Bundle bundle The family.
 * @return Moc3Document The document.
 */
internal fun loadMoc3Family(bundle: Moc3Sidecars.Bundle): Moc3Document {
	val files = bundle.files.associate { file -> file.name to file.bytes }

	return assertIs<Moc3Document>(assertIs<DocumentLoad.Loaded>(buildMoc3Document("/rigs/gate.moc3", "gate.moc3", files.getValue(bundle.mocFileName)) { reference -> files[reference] }).document)
}

/**
 * A puppet's drawables that carry a skin.
 *
 * @param PuppetModel puppet The puppet.
 * @return List<Drawable> The skinned drawables, in the puppet's order.
 */
internal fun skinnedOf(puppet: PuppetModel): List<Drawable> = puppet.drawables.filter { drawable -> drawable.skin != null }

/**
 * The puppet with each skinned drawable's triangles in one fixed order, and no drawable of [created] sampling
 * through another.  A file draws a skinned mesh segment by segment and binds each drawable's art to the drawable.
 *
 * @param PuppetModel     puppet  The puppet.
 * @param Set<DrawableId> created The drawables a session made.
 * @return PuppetModel The puppet as it compares with one read from a file.
 */
internal fun asAFileGivesIt(puppet: PuppetModel, created: Set<DrawableId> = emptySet()): PuppetModel =
	puppet.copy(
		drawables =
			puppet.drawables.map { drawable ->
				val mesh = drawable.mesh
				val bound = if (drawable.id in created) drawable.copy(textureSourceId = null) else drawable

				if (drawable.skin == null || mesh == null) {
					bound
				} else {
					val sorted = mesh.indices.asList().chunked(3).sortedWith(compareBy({ triangle -> triangle[0] }, { triangle -> triangle[1] }, { triangle -> triangle[2] })).flatten().toIntArray()

					bound.copy(mesh = DrawableMesh(mesh.positions, mesh.localPositions, mesh.uvs, sorted))
				}
			},
	)