package org.umamo.edit.clipboard

import org.umamo.edit.SelectionTarget
import org.umamo.edit.clipboard.KeyClipboardTestRig.keysAt
import org.umamo.edit.keyform.withTrackKeyRemoved
import org.umamo.runtime.model.ArtSource
import org.umamo.runtime.model.ArtSourceId
import org.umamo.runtime.model.ChannelGrids
import org.umamo.runtime.model.ChannelValue
import org.umamo.runtime.model.Deformer
import org.umamo.runtime.model.DeformerId
import org.umamo.runtime.model.FormChannel
import org.umamo.runtime.model.KeyformOwner
import org.umamo.runtime.model.KeyformTrackRef
import org.umamo.runtime.model.OrgChild
import org.umamo.runtime.model.Parameter
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Pins what a copy of keys holds. */
class KeyCopyTest {
	private val rig = KeyClipboardTestRig
	private val model = rig.model()

	@Test
	fun aCopyGroupsItsKeysByTrackAndParameter() {
		val keys = model.keysAt(rig.faceShape, rig.turn, 30f, -30f) + model.keysAt(rig.faceOpacity, rig.turn, 0f) + model.keysAt(rig.faceShape, rig.nod, 0f)
		val copy = assertNotNull(model.keyCopyOf(keys, mapOf(rig.nod.id to 12f), setOf(SelectionTarget.Drawable(rig.ear))))

		assertEquals(4, copy.count)
		assertEquals(
			listOf(Triple(rig.faceShape as KeyformTrackRef, rig.turn, listOf(-30f, 30f)), Triple(rig.faceOpacity, rig.turn, listOf(0f)), Triple(rig.faceShape, rig.nod, listOf(0f))),
			copy.keys.map { entry -> Triple(entry.track, entry.parameter, entry.values) },
		)
		assertEquals(mapOf(rig.turn.id to 0f, rig.nod.id to 12f), copy.pose, "every parameter the tracks are keyed on, at its default when the pose does not name it")
		assertEquals(setOf<SelectionTarget>(SelectionTarget.Drawable(rig.ear)), copy.selection)
	}

	@Test
	fun aShapeRemembersWhatItIsMeasuredFromAndAValueDoesNot() {
		val copy = assertNotNull(model.keyCopyOf(model.keysAt(rig.faceShape, rig.turn, 30f) + model.keysAt(rig.fringeShape, rig.turn, 30f) + model.keysAt(rig.leftArmShape, rig.turn, 30f) + model.keysAt(rig.faceOpacity, rig.turn, 30f), emptyMap(), emptySet()))

		assertEquals(listOf(ShapeFit(null, false, ShapeSize.Mesh(3)), ShapeFit(null, false, ShapeSize.Lattice(1, 1)), ShapeFit(null, false, ShapeSize.Pivot), null), copy.keys.map { entry -> entry.fit })
		assertEquals(ShapeFit(rig.fringe, true, ShapeSize.Mesh(3)), model.shapeFitOf(rig.shapeOf(rig.strand).owner))
	}

	@Test
	fun aLaterEditDoesNotReachACopy() {
		val grid = model.drawables.single { drawable -> drawable.id == rig.ear }.geometryGrid
		val copy = assertNotNull(model.keyCopyOf(model.keysAt(rig.earShape, rig.turn, 30f), emptyMap(), emptySet()))
		model.withTrackKeyRemoved(rig.earShape, rig.turn, 2)

		assertSame<Any?>(grid, copy.keys.single().grid)
	}

	@Test
	fun keysThatAreNotThereMakeNoCopy() {
		assertNull(model.keyCopyOf(emptyList(), emptyMap(), emptySet()))
		assertNull(model.keyCopyOf(listOf(Triple(rig.earShape, rig.turn, 9), Triple(rig.earShape, rig.nod, 0), Triple(rig.shapeOf(rig.cheek), rig.turn, 0)), emptyMap(), emptySet()))
	}

	/** The rig with the strand under one warp in another and shape keys on it, and an opacity on the part. */
	private fun withMoreKeys(): PuppetModel =
		model.copy(
			deformers = model.deformers.map { deformer -> if (deformer is Deformer.Warp && deformer.id == rig.tuft) deformer.copy(parent = rig.fringe) else deformer },
			drawables = model.drawables.map { drawable -> if (drawable.id == rig.strand) drawable.copy(parentDeformerId = rig.tuft, geometryGrid = rig.keyed(rig.turn, 0f to rig.moved(0f, 0f), 30f to rig.moved(0.1f, 0f))) else drawable },
			parts = model.parts.map { part -> part.copy(channelGrids = ChannelGrids(mapOf(FormChannel.OPACITY to rig.keyed<ChannelValue>(rig.show, 0f to ChannelValue.Scalar(1f), 1f to ChannelValue.Scalar(0f))))) },
		)

	/** This is how a copy made in another editor is put together again. */
	@Test
	fun theSameCopyCanBeMadeFromTheModelACopyHolds() {
		val puppet = withMoreKeys()
		val pose = mapOf(rig.nod.id to 12f)
		val tracks: List<Pair<KeyformTrackRef, Parameter>> =
			listOf(
				rig.faceShape to rig.turn,
				rig.faceShape to rig.nod,
				rig.faceOpacity to rig.turn,
				rig.fringeShape to rig.turn,
				rig.leftArmShape to rig.turn,
				rig.shapeOf(rig.strand) to rig.turn,
				rig.glueIntensity to rig.turn,
				rig.opacityOf(KeyformOwner.Part(rig.body)) to rig.show,
			)

		for (chosen in tracks.map { track -> listOf(track) } + listOf(tracks)) {
			val keys = chosen.map { (track, parameter) -> Triple(track, parameter, 1) }
			val copy = assertNotNull(puppet.keyCopyOf(keys, pose, emptySet()))
			val again = assertNotNull(copy.model.keyCopyOf(keys, copy.pose, emptySet()), "$chosen")

			assertEquals(copy.keys.map { entry -> listOf(entry.track, entry.parameter, entry.values, entry.fit) }, again.keys.map { entry -> listOf(entry.track, entry.parameter, entry.values, entry.fit) })
			copy.keys.zip(again.keys).forEach { (entry, same) -> assertSame<Any?>(entry.grid, same.grid, "${entry.track}") }
			assertEquals(copy.pose, again.pose)
		}
	}

	/** The rest of the puppet, its art above all, must not go to the other editor, nor be kept once the puppet is closed. */
	@Test
	fun theModelACopyHoldsHasOnlyWhatItsKeysAreOf() {
		val puppet = withMoreKeys().copy(atlas = PuppetAtlas(storedUvsAddressPages = false), sources = listOf(ArtSource(ArtSourceId("art-0"), "art.psd", path = null, format = "psd")))

		/** What the model of a copy holds: its drawables, deformers, and parts, how many glues, and its parameters. */
		fun heldFor(track: KeyformTrackRef, parameter: Parameter): List<Any> =
			assertNotNull(puppet.keyCopyOf(listOf(Triple(track, parameter, 0)), emptyMap(), emptySet())).model.let { held ->
				assertEquals(PuppetAtlas.Empty to emptyList<ArtSource>(), held.atlas to held.sources, "$track")
				listOf(held.drawables.map { drawable -> drawable.id }, held.deformers.map { deformer -> deformer.id }, held.parts.map { part -> part.id }, held.glues.size, held.parameters)
			}

		assertEquals(listOf(listOf(rig.face), emptyList<DeformerId>(), emptyList<Any>(), 0, listOf(rig.turn, rig.nod)), heldFor(rig.faceShape, rig.turn), "a shape on two parameters")
		assertEquals(listOf(listOf(rig.strand), listOf(rig.fringe, rig.tuft), emptyList<Any>(), 0, listOf(rig.turn, rig.nod)), heldFor(rig.shapeOf(rig.strand), rig.turn), "the warp its shape is measured from, and the one above it")
		assertEquals(listOf(emptyList<Any>(), listOf(rig.leftArm), emptyList<Any>(), 0, listOf(rig.turn)), heldFor(rig.leftArmShape, rig.turn), "a bone")
		assertEquals(listOf(listOf(rig.face, rig.ear), emptyList<Any>(), emptyList<Any>(), 1, listOf(rig.turn, rig.nod)), heldFor(rig.glueIntensity, rig.turn), "a glue and what it joins")
		assertEquals(listOf(emptyList<Any>(), emptyList<Any>(), listOf(rig.body), 0, listOf(rig.show)), heldFor(rig.opacityOf(KeyformOwner.Part(rig.body)), rig.show), "a part without what is in it")
	}

	/** It is written as a document of its own, where every object has a place and no part holds one that is not there. */
	@Test
	fun theModelACopyHoldsHasEveryObjectInItsTree() {
		val held = assertNotNull(withMoreKeys().keyCopyOf(listOf(Triple(rig.opacityOf(KeyformOwner.Part(rig.body)), rig.show, 0), Triple(rig.shapeOf(rig.strand), rig.turn, 0)), emptyMap(), emptySet())).model

		assertEquals(listOf(OrgChild.Part(rig.body), OrgChild.Drawable(rig.strand)), held.rootChildren)
		assertTrue(held.parts.single().children.isEmpty())
	}
}