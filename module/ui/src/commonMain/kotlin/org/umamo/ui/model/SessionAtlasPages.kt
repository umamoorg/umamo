package org.umamo.ui.model

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.umamo.edit.EditorSession
import org.umamo.render.PuppetTextures
import org.umamo.render.SourceArtRasters
import org.umamo.render.deriveAtlasTextures
import org.umamo.runtime.model.PuppetAtlas
import org.umamo.runtime.model.PuppetModel
import org.umamo.storage.UmamoLog
import org.umamo.ui.viewport.AtlasPageBinding

/**
 * Tracks the effective atlas pages for the session's current [PuppetAtlas].
 *
 * Pages are derived state outside undo history.  Lookup is memoized by atlas reference identity,
 * keeping the baseline plus one derived entry so redo hits the cache without retaining old full-size
 * page sets.  UI-thread confined; derivation runs on [Dispatchers.Default].
 *
 * @property EditorSession    session          The session whose model drives resolution.
 * @property PuppetAtlas      baselineAtlas    The imported document's atlas value.
 * @property PuppetTextures   baselineTextures The imported document's decoded pages.
 * @property SourceArtRasters artRasters       The source-art pixels used to compose derived pages.
 */
class SessionAtlasPages(
	private val session: EditorSession,
	baselineAtlas: PuppetAtlas,
	baselineTextures: PuppetTextures,
	private val artRasters: SourceArtRasters,
) {
	private val baseline = AtlasPageBinding(baselineAtlas, baselineTextures)

	// The one derived generation kept beyond baseline; replaced wholesale on the next derivation.
	private var derived: AtlasPageBinding? = null

	private val mutableBinding = mutableStateOf(baseline)

	/** The pages the current model's atlas denotes, paired with that atlas value. */
	val binding: State<AtlasPageBinding> get() = mutableBinding

	/**
	 * Seeds the derived slot with pages the caller already composed for [atlas], so the model commit
	 * that follows resolves by cache hit instead of composing the same pages again.
	 *
	 * @param PuppetAtlas    atlas    The atlas value the pages belong to.
	 * @param PuppetTextures textures The composed pages.
	 */
	fun prewarm(atlas: PuppetAtlas, textures: PuppetTextures) {
		derived = AtlasPageBinding(atlas, textures)
	}

	/**
	 * Follows the session's model until cancelled, publishing the binding for every atlas change.
	 * Launched once by the host beside the other session collectors.
	 */
	suspend fun follow() {
		session.model
			.distinctUntilChanged { previous, next -> previous.atlas === next.atlas }
			.collectLatest { model -> publishFor(model) }
	}

	/**
	 * Publishes the page textures that match a model's atlas, building them only for an atlas not seen before.
	 *
	 * @param PuppetModel model The session's current model.
	 */
	private suspend fun publishFor(model: PuppetModel) {
		val atlas = model.atlas

		if (mutableBinding.value.atlas === atlas) {
			return
		}

		if (atlas === baseline.atlas || atlas == baseline.atlas) {
			mutableBinding.value = baseline

			return
		}

		derived?.let { cached ->
			if (cached.atlas === atlas) {
				mutableBinding.value = cached

				return
			}
		}
		val textures =
			withContext(Dispatchers.Default) {
				deriveAtlasTextures(model, artRasters, baseline.textures.premultipliedAlpha)
			}
		val next =
			if (textures != null) {
				AtlasPageBinding(atlas, textures)
			} else {
				// Fall back to the previous pixels under the new atlas so the viewport does not freeze.
				UmamoLog.error("atlas pages: the current atlas is not derivable; keeping the previous pages")
				AtlasPageBinding(atlas, mutableBinding.value.textures)
			}
		derived = next
		mutableBinding.value = next
	}
}