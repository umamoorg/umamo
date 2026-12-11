# TODO

## Documentation
* Have a full model/ map made in docs/. (When everything is done.)

## Deferred
* GPU glue: multi-pair seam vertices (deferred 2026-06-21)
* Android GLES renderer backend (deferred 2026-06-21)

## WORK STEPS - 2026-11-30
1.) (Everything required for glue, deformers, and so on.)
2.) UMA Format - Mostly done, a few final pieces to go through.  I'm leaving it "unfinished" as pre-v1.0 for the format until Umamo 1.0 is ready to release.

## 0.7.0 Goals - January
1.) Rotation Deformer Gizmos and Editing
2.) Proper Bone and Skeleton System
3.) Glue Gizmos and Editing (If needed at all.  Bone weighting may not require this.)
4.) Modifiers - Generate -> Mirror - This will also seed being able to mirror things along with other potential modifiers.
5.) Copy Paste System

### 0.8.0 Goals - February
1.) (Tentative) Brush/Tool Backend Machinery.  See: https://github.com/umamoorg/umamo/pull/376
2.) Physics
3.) Automatic File Backup
4.) Pen Input Work

### 0.9.0 Goals - March
1.) Android Tablet Work - I expect that this will take up a good portion of time since it needs the build system, render layer, UI adjustments, and pen input work.

### 1.0.0 Goals - June/July
1.) Polish UMA.md format document and publish it.
2.) Big release!~

## VERY IMPORTANT
* Hire translators for localization.
* Final pass on keyboard shortcuts.
* Final pass on default settings.
* Final pass on default workspace layouts.
* Final pass on theme colors.
* Hire artist to make the application icon.
	* Horse is critical.
* Hire artist to make the DMG background art.
	* Chibi Tamamo carrying the icon to the application folder.

## Skeleton System
* Bones
	* Edit Mode - Need to show the head and tail as X/Z values instead of handling them like mesh points.  Mesh points was a good interim solution, but we need them to be bones.
	* Pose Mode should be the rotation in the Transform.  We can have the head and tail there for directly setting those positions, but it is kink of wonky right now.  Setting the head position also moves the tail which is unexpected.
	* Enable Z/X axis lock.
	* Need to store twist as well to rotate around Z.  This will be similar in concept to storing depth for lattices.
		* Inferred local rotation calculations and display?
	* Create the 3D bone look from Blender's design.  I want to change it up to have a marker to determine which is the local rotation front side.
	* What is the point of base angle if it changes angle in synchronization with it?

## Bugs
* Gate generate mesh when editing deformers.

## Inconsistencies
* Lattice is in the pose key pie menu instead of warp deformer.  I need to decide how to standardize this terminology.

## Warp Deformers and Probably Drawables and Parts Too
* Store the rotation information.  This can be used for depth features.  Also, when rotating it is changing the size since the size is based on straight up rectangle around the item.  This means that when adjusting the size of a rotated warp deformer it changes it in a dimension that is not along the original axis.
	* Might have to introduce scale in addition to size.

## Drawables
* Transform is not live updating when transforming.  Only when selected with a warp.

## Refactoring
* Commands
	* *Commands.kt should inherit from the same base class and set definitions for functions.
	* CommandAvailability calls should be in the base CommandRegistration.kt or if they are specific to that Commands.kt, add it into the global table at registration.
		* For example, ModeCommands.kt has one that could be global.

## Operation Strip
* Scale Objects, Move Objects, Rotate Objects - Should live update when scrubbing.  

## Outliner and Other Areas
* When right clicking on a row that will take the action, it should highlight it.  For example, if I right click on a drawable that is not the current selection, it should become temporarily highlighted so that it is obvious that I'm adding a bone to that drawable.

## ktlint
* New Rule: Properties should be at the top of the file.(private val, public val, etc.)

## Colors
* Change viewport.deformer.latticePending to not be so close to the selection orange.

## Documentation
* Add a note somewhere in the repository and the web site asking game developers to please credit Umamo in the game credits if they used it as part of the development.

## User Stories
* glTF export for easy import into game engines.  (Requested; far future.)
	* Shares buffer/accessor concepts with UMA's bulk-geometry encoding decision (docs/plan/uma-format.md U1), and would slot into the Document › Runtime export-targets model (§ Properties Panel).
* From CrystalorImLisa on Reddit: The ability to mirror deformers and drawables along with their key frames.
	* Umamo solution: Select a deformer and the drawable -> Duplicate -> Mirror X (On the duplicate) -> Do some minor UV clean up -> Done!
	* https://www.reddit.com/r/Live2D/comments/1uy0871/is_there_a_way_to_duplicate_a_warp_deformer/

## Deformers
* Generation
	* Create a standardize skeleton naming system like Blender uses for L/R flipping and detection.  This could eventually be used to import artwork layers in grouped layers and automatically apply bones.

## Bugs
* Geometry rotation +/-180 degrees results in a weird zoom instead of rotating after key framing.(My past self should have explained the reproduction steps for this.)

## Artwork Import
* Automatic visual matching of imported artwork layers to layers cut from a texture atlas after a MOC3 to CMO3 conversion.

## Puppet Model, CMO3, MOC3
* Glue

## Deleted References (Unused Data)
* Add a Blender like unused data to inspect and clean up dead references.

## Object/Edit Mode Switch
* When there is no drawable selected, a default is found to select.  However, this does not update the selection and leaves the Properties and Outliner panels in a bad state.  The Properties shows nothing and Outliner has nothing selected.

## Keyform Sheet
* Search in header.
* Option to isolate a single track of the keyform sheet to allow scrubbing only that track.  This would allow debugging an individual keyform to determine if the problem is coming from the entire parameter or just that keyform.

## Depth Inspector
* A new area, "3D" Viewport that allows inspecting how a lattice and mesh are deforming.
	* Drawable meshes are in 2D, but the optical illusion of them getting squished may not be obvious to some.
	* Meshes would show as flat on their 2D plane.
	* Lattices would show in 3D lifted from the depth information.
	* Pan, zoom, and orbit around.
	* Show the red/green/blue coordinate help in the top right corner.
	* Overlay text to show current rotation.
	* Lattice vertices should be colored by their current Y+/- position.
	* Option to show drawable meshes in 3D shape with a header control to toggle it.

## Outliner
* Expand/Collapse Hierarchy (May apply to other list based areas as well.)
* Delete on context menu is missing the X accelerator indicator.

## Tools, Shortcuts, and Gizmos
* Improvements
	* New Icons (For myself to get/make.)
	* Replace magnet from the cursor/selection menu.
	* The Tabler icons on the toolbar are probably fine, but I will check what is available from the Blender icons.
	* Add main menu to the right of Select with the existing context menu add commands.
* Toolbar - Needs a pull tab.

## Mesh and Lattice
* Mint a default form on creation/generation.
	* Command to set the current form as the default.  For meshes, possibily an additional option to reset to the UV shape.
	* Command to reset to default.
	* This can be used to improve the To Shape command.  Using a different surface after having already committed another surface usually results in a mangled lattice.  Having the default form can be used to start from a fresh state.
	* I encountered an issue when working on the 3D barrel demonstration.  After I keyed off the default warp pose I had no way to reset it back to default and with it bent in a circle that would be a pain in the ass to fix manually.
	* CMO3/MOC3 import - Mint the default form from the default pose.  This won't be accurate since some poses will be off default, but the escape hatch is the command to set the default form.

## Mesh Generation
* Possibly rip out a lot of the dumb bullshit that I did or make better presets.  I want nice triangulated quads across simple surfaces.

## Overlay Toggles
* When entering pose or edit mode with both a mesh and deformer selected it shows only the type of the active selection.  Having the other types show as a wireframe by default would be useful for visual inspection.
	* Investigate making the wireframe overlay scoped to selected in the overlay options.  This might not be the best way to implemented and/or over complicated.
* Improvements
	* Objects:
		* Rotation Deformers, separate from Warp Deformers.  Might end up being called bones, skeleton, or something else. (Deferred until rotation deformers are built.)

## Object and Mesh Editing
* Improvements
	* Mirror along X/Z axis, mirror with 2D cursor as the axis.  Note: This is a small divergence to Blender's style.  In Blender there is an origin for each object that can be moved to different places.  Umamo still has the centroid origin calculated, but no way to move it or even if it was moved, a way to store it.
	* Extrude(E) - Extrude an edge creates triangle cut quad automatically.

## Texture Authoring/UV Editor
* Follow Selection Header Control - Split it into options and images.
	* New custom image selection control.  This will also be an entry point for adding artwork.
	* Support renaming images.
* Improvements
	* Ability to have unplaced tiles.  For example, guide images don't need to be in the atlas, but any imported at the moment are forced into an atlas.
	* Set custom texture size.  Right now it is automatic from the atlas packer, but there needs to be a way to manually set the page size.
* Bugs
	* When relinking EricaTamamo.psd in EricaTamamo.cmo3 it results in some layers getting fringe artifacts like what was experienced in the past.

## UV Editor
* Bugs/Improvements
	* Rip and Vertex Slide could be implemented for UV.
		* Do a study to determine if rip functionality is really needed.  It is definitely needed for 3D work, but for 2D work I think it is less useful.  Though I'm curious what people would create with the functionality being available.
	* Pixels outside of the canvas still need to render.
	* B(Armed box select) and C(Circle select) need to be enabled in object mode.  This will come after the toolbar pass and introduce the toolbar to the UV Editor.
* UV Snap Pie
	* (Deferred) Selected to Adjacent Unselected - Moves selection to adjacent unselected element.
		* Implementation difficulty: This moves the UV vertex that has been disconnected from its sibling, which is one vertex in the mesh, on top of each other.  We will have to either walk the UV/mesh to find the sibling or store it.  Selected to Adjacent Unselected is only needed if rip is supported in UVs.
* Relax/Pinch tools - deferred; needs brush machinery (radius cursor, per-stroke commits) that nothing else has yet.

## Mesh and UV Editor Gizmos
* Improvements
	* Hold CTRL to enable snapping for rotation and grid placement.

## Keyform Sheet
* Copy and paste keys.(Needs the entire copy and paste system to back it first.)

## Pie Menu
* Restore the cardinal(number pad) layout of the pie menu number and make it a user interface setting.  Sequential and Cardinal.

## Shortcuts
https://hollisbrown.github.io/blendershortcuts/ - I should make a page like this demonstrating the shortcuts for Umamo.

## Properties Panel
* Improvements
	* Parts and deformers still have no editable transform: Needs the deformer → part → mesh cascade.
	* Do another pass on the keyed parameter/property highlight colors.  Why does off key filled color appear as grey over green?
* Single/multiple relation pickers.
	* Improvements
		* Change icon on picker to an eyedropper.
		* Remove "Select All" and other text related copy commands that are clashing with the other commands visually.(Or rename them?)  Maybe just make Select say Select Part, Select Deformer, or Select Drawable.

## Parameters
* Parameter templates:
	* Need a way to apply these without having to do a fresh import.

## Tooltips
* Consider swapping to BasicTooltipBox in the future to get rip of the desktop and Android split of TooltipArea.  BasicTooltipBox is more recent as of writing this, July 2026, is being actively iterated against.

## Keymap
* Keymappings will need to become area contextual.  For example: P is pin in the UV editor area.  Once the Separate operation(Into multiple drawables) exist, if we want to match Blender's P shortcut for that then it has to become contextual per area.

## Format

### File
* Automatic Backup

### UMA (Native File Format)
* Improvements
	* Format icon helper - Display thumbnail as the icon with the Umamo logo overlaid.  Requires an installer.

See the roadmap: docs/plan/art-sourcing-pipeline.md § Phase G — the source-agnostic container is designed there.
See format planning document: docs/plan/uma-format.md

## Import
* MOC3 sidecar discovery on Android.  MOC3 might be a desktop only feature.

## Render
* GPU glue: multi-pair seam vertices — latent correctness gap; see Claude Notes § GPU glue: multi-pair seam vertices.

## Glue
* Glue intensity is keyable but has no Properties home(glue is not selectable).  See Claude Notes § Glue intensity has no editable home.

## UI
* AreaHeader/Viewport2DHeaderControls
	* Font size and icon sizes don't line up resulting in the font being 1px offset.(Lots of manual tweaking is required.)
* Merge pie menu icons.
* Zoom increment needs to scale up logarithmically as the zoom increases.  We can make it a setting have it turned on by default.
* Menu - New Items
	* Edit
		* Cut/Copy/Paste
* Menu - Standardize short/context names for menus.  For example, Rename Workspace has the short Rename in the menu since it is contextually under the Workspace menu.

## Pie/Context Menu
* Rework pie and context menus to inherit base sets of actions.  For example, right now using the K pie menu on a combined axis results in it going from the pie menu to a context mennu.  If both the pie and context menus use the same lists of commands they can programmatically open the correct kind of menu.  So an invoked pie menu will cascade into another pie menu.

## Theme Colors
* Ability to edit ALL the theme colors (the UmamoColors palette) for a custom look through preferences.  For example, in Blender I make my vertex colors as ff00ec(unselected), ff7a00(selected), and 7de400(active selection) since it is easier for me to see.
	* The color-blind-assist first pass — vertex/edge/face gizmo colors plus the selection highlight — already exists in Settings > Colors.

## DRY/Standardization
* Fields like PropertyFieldRow need to take a key use use that to get the correct resource key automatically instead of passing it.
	* For Example: properties_field_base_angle - "base_angle" -> Expanded out to `properties_field_base_angle` and `properties_field_base_angle_description`.
	* There are plenty of places in the code base that are passing the values around like this at the moment.  Difficulty: .* import level maybe?  I need to read up on the Kotlin compiler optimization to determine if this will be an issue.
	* operatorParameterDescriptionRes also is the start of something of what I am thinking, but hardcoded.

## Settings
* Keybinding - input.keybinding (Includes keyboard, mouse, and pen buttons.)
	* Search field for bindings.
	* Dim or use a different color for "Unbound".
	* Multiple binds for the same shortcut.  The command palette has two bindings in the default preset, but no way to edit them.
	* Z/X axis lock and other context dependent keys need to be exposed in the key map along with indicating their context.
* Pen Binding (JPen, Wacom) - input.pen (Includes pen, pressure, and things related to the radial menu.)
* Quick Setup
	* Versioned Settings
	* Import from Previous
	* Auto Key Enable/Disable - This is for migrators from Cubism since Cubism automatically keys.
* New Settings
	* Setting to make Left Click, instead of ALT+Left Click, the default to activate the popup overlap picker.

## Keybindings
* Audit default keybinding maps for Blender and Cubism styles.

## Future Feature Wishes
* Pose Reference - A poseable and adjustable 3D mannequin model for overlay reference.
* Normal map, emission, metallic, and reflection shaders for texturing.
* Key/mouse/pen input overlay for recording/streaming.
* History playback for proof of work.  The history system is there, but that is a lot of track over a long session.  So capture a snapshot every time period or number of snapshots.
* A proper bone skeleton system with bendy bones.
* Parameter Frame by Frame animation: A quick setup to select multiple drawables and define them as a frame by frame animation.(Instant on/off opacity.)
* MIDI Protocol Support
* Multiple Monitor Support

## Rights Management
* One time, permanently dismissable message dialog informing users to not edit MOC3 files without permission from the author.

## Build and Distribute
* Eventually get installers, signing, and automatic updates setup.

## MacOS
* Zoom with the touchpad on my 2014 Macbook Pro is glitchy.  It will jump around and even go the wrong direction.

## Input

### Pen backend + radial menu (sketch, deferred)

Sketch:
- Settings: `input.pen.backend` ("auto"/"native"/"jpen"/"disabled"), later `input.pen.pressureCurve` etc.
- A `PenInput` seam (commonMain interface) producing pressure / tilt / barrel buttons, `expect`/`actual`: Android `actual` via `MotionEvent` (`getPressure`, `getAxisValue(AXIS_TILT/ORIENTATION)`) in the viewport pointer pipeline (Android pen is the easier, priority target per the thesis); desktop `actual` via JPen or Wintab / Windows Ink behind the seam (the risky part — no clean Compose-desktop pressure path). Barrel buttons bind to commands through the existing action registry.
- Radial menu: a commonMain Compose overlay whose entries come from the action registry, opened by a pen-bound action / long-press — the keyboardless-tablet entry point that carries tool switching and reaching Preferences (per CLAUDE.md).
- `PenSection`: backend dropdown now, pressure-curve editor later; replaces the stub.
- Why deferred: desktop pressure integration + the radial menu + a per-mode keymap context model is a feature of its own. Plan separately once Phase 3's keymap foundation lands (the radial menu and barrel-button binds reuse it).

## Command Palette
* Icons for commands - Long tail feature, would need to add a lot of icons.  We can reuse the existing icons for current commands such as editor/select modes.

## Status Bar
* The second iteration to improve the status bar brought in better status messages and hints.  Eventually:
	* Better hint icons: Keys need more styling, (Ctrl) + (V), bubbles around them.
	* The updated shortcut hints are better, but eventually the system will need to be fully overhauled as the program becomes more complex.

## Pose Palette/Library
* Cubism 5.4 added a "Model state set" which is just a pose library.  The data is saved into the CMO3 file.  This should be easy to implement and store in the native UMA format.

## Color Space and Management
Right now the goal is to support sRGB from ingest to output with full correctness.  Eventually we want to be able to add linear color space, HDR, and so on.  While vtubers typically are 100% sRGB(art, edit, broadcast) some game developers may opt for different color spaces and require that flexibility.  I'm tentatively planning this work for Q1 2027.

## Stable Pad
* Build Firmware ^_~

# Claude Notes

## GPU glue: multi-pair seam vertices (deferred 2026-06-21)

**What.** The GPU glue weld (`PuppetRenderer` two-pass; `module/render/src/commonMain/.../puppet/`) stores **one
partner per vertex** in its per-vertex glue attribute (partner global index, glue index, weld weight; planned
by `planGlueLayout`, consumed by `glueVertexShader`). If a single mesh vertex participates in **more
than one** glue pair — e.g. a corner vertex shared by two seams — only the last-written pair survives, so the
GPU applies **one** weld where the CPU `applyGluesResolved` applies **both, sequentially**. That would diverge
from the CPU/oracle at such shared verts.

**Why it's fine right now.** Erica's four glues have **disjoint** seam vertices (no vertex is in two pairs),
so the GPU render is pixel-perfect vs the CPU (maxDiff 3/255, 0 px >8). The corpus has one model with shared
seam verts: modelF, whose SIDE_HAIR_BLUE_R3 (280 vertices) is glued to four color variants with up to four
pairs per vertex; `GlueSeamGapProbeTest` (2026-10-04) puts the CPU/GPU difference there at most 0.26 px at
a 1600x900 fit, so the gap is real but sub-pixel on the corpus.

**Detection.** Add a glue-aware per-vertex check: run the two-pass GPU glue, transform-feedback-capture the
**post-weld** positions, and diff against the CPU `applyCpuDeform` (which includes glue) on a model whose
glue pairs share vertices. (The existing `GpuDeformValidationTest` only validates the pre-glue deform.)

**Fix options (when/if it bites).**
1. Per-vertex support for *N* partners: widen the glue attribute to a small fixed array (or an indexed side
	buffer) and loop the welds in the shader **in the CPU's pair order** so the sequential result matches.
2. Detect shared seam verts at import and fall those specific glue meshes back to CPU glue (the hybrid path),
	keeping the rest on the GPU.

## Glue strength past its keyed range (found 2026-10-06)

**What.** A glue intensity track sampled at a parameter outside its keys falls back to the glue's static
intensity (1 for every MOC3 import): `ChannelGrids.scalarAt` returns the static when the pose is out of the
track's range (`module/runtime/.../eval/ChannelSampling.kt`, read by `preparePose` in `DeformPrepare.kt`).
That is the sampler's deliberate rule for every channel ("out of range never hides", so keying opacity on a
narrow parameter cannot make art vanish).  `docs/format/MOC3-ThirdParty.md` (around L109) says an
out-of-range parameter sets a glue's strength to 0 instead, and marks that claim untested itself.

**Why it is not fixed.** No corpus glue is out of range at rest (`GlueSeamGapProbeTest`), the behavior
changes the art in both the CPU and GPU paths, and which value the official runtime uses is a question for
the oracle against the official Core, not for a guess.

## Glue intensity has no editable home (deferred 2026-07-29)

**What.** `Glue.intensity` is a real keyable channel — `FormChannel.GLUE_INTENSITY`, with a static on
`Glue` and a track in `channelGrids` — and the keyform sheet already renders a row per glue and can move,
insert and delete its keys. What it has nowhere is a **Properties** home: there is no `SelectionTarget.Glue`,
no outliner entry, and no property section, so intensity cannot be typed, scrubbed, or keyed with `I` the
way every other channel now can. `:edit` also has no `withGlueIntensity` / `setGlueIntensity`; the only
writes are whole-object reconstructs inside the keyform and topology ops.

**Why it's fine right now.** The channel is reachable where it matters most — the sheet — and intensity is
the least-touched of the keyable channels (a weld is usually 1.0 and left alone). Nothing is silently
broken: an unexposed channel simply cannot be edited, rather than being editable and wrong.

**What giving it a home costs.** Four things, none of them local:
1. A new `SelectionTarget.Glue`, which touches selection, the outliner, the relation-pick system, and every
	exhaustive `when` over selection targets.
2. A stable identity story. A glue has **no id** — `KeyformOwner.Glue` addresses it by the `(meshA, meshB)`
	pair precisely because a list ordinal is not stable across edits (`KeyableTarget.kt`).
3. `Glue` is a plain `class`, not a `data class`, so it has no `copy()`; every rewrite reconstructs the full
	constructor. A `withGlueIntensity` must do the same.
4. An outliner presence raises a design question that has never been answered: where does a glue *sit* in a
	tree organised by parts and deformers, when it belongs to neither and welds two meshes that may be far
	apart in it?

**Fix sketch (when/if it bites).** The cheap half is `withGlueIntensity` / `setGlueIntensity` plus a
`GlueChange`, following the standard three-file property-op pattern — that alone would let the sheet's
context menu and `I` write the static. The expensive half is selectability, and is worth deferring until
there is a second reason to want it.

## A notice dialog for art the atlas could not place (requested 2026-10-13)

**What.** When a pack leaves art unplaced, or refuses an operation, the rigger hears about it only through
a status-bar notice and log lines.  Alexia wants a notice dialog that lists each failure with options to
fix it - an allowed exception to her no-dialogs rule.  The places that report a pack failure today:
1. Add Artwork, Reload, Match Automatically, and Replace Artwork (`packNewTilesAround`,
	`module/ui/.../model/artwork/AddArtworkFlow.kt`): new art, or art the document has not placed yet, that
	does not fit stays unplaced with a `SourceArtImportNotice.LayerLargerThanPage` / `LayerNotPacked` note
	(since 2026-10-13 such art is retried by every artwork pack and placed once it fits); placed art the pack
	would lose refuses the whole operation (`PackAroundOutcome.Refused`).
2. Generate Mesh from Art (`packGrownTilesAround`, `module/ui/.../model/mesh/GenerateMeshPipeline.kt`): a
	grown tile that cannot fit refuses the run (`GenerateMeshOutcome.PackRefused`, `notice.mesh.packRefused`).
3. Repack Atlas (`repackRefusals`, `module/ui/.../model/repack/AtlasRepackFlow.kt`).

**The case that prompted it.** LimeBirb's `Layer1`, a 9000 x 8500 canvas-sized background, is larger than
the 8192 px page cap (`MAX_IMPORT_PAGE_SIZE`), so every import leaves it unplaced, and nothing tells the
rigger what they could do about it.

**Options the dialog could offer (a starting point, not a decision).** Scale the layer's art down on its
tile; allow a larger page for this document (weighed against what the target runtimes load); leave it
unplaced on purpose so the dialog stops asking; for a refused generation, lower the Outer Margin or unpin
the tile.  Each is its own design question.

## Relink after a binding-only relink carries from the wrong frame (found 2026-10-16)

**What.** A relink with no file to read (`RelinkArtworkRequest(art = null)`) changes a tile's binding alone: the tile keeps its old layer's pixels and size while its binding names the new layer.  A later relink that pulls art onto that tile carries its meshes from the BINDING's inventory row (`ArtworkReloadPlanner.replaceTile`, `oldInventory`), which describes where the new-bound layer sits, not where the tile's pixels came from - so the carried UVs shift by the distance between the two layers and the drawable samples the wrong pixels.

**Why it showed now.** The exact outgrown test (auto-mesh Phase 5a) reads the texture mapping and flags the shifted mesh; the bounding-box test it replaced compared canvas positions and did not.  `ReloadArtworkFlowTest`'s last step walked exactly this sequence; it now relinks a tile whose binding matches its pixels.

**Fix options.** Record the frame a tile's pixels were read at on the tile itself (it is the inventory row of whatever layer last filled it), or have a binding-only relink also retarget the tile's recorded frame; either way the carry would read the pixels' own origin.

## Menus aimed at one item: two ways to name the argument (deferred 2026-11-22)

**What.** A menu's rows get the thing they act on in one of two ways.  A row can name it as the menu is resolved (`CommandMenuRow.Members(group, argument = ...)`: workspace tabs in `WorkspaceTabs.kt`, relation fields and mask entries in `RelationMenus.kt`), or the builder can be handed it as the menu opens (`rememberCommandMenuFor(rows)`, which the Parameters panel uses so it resolves a row's menus once and not once per row).  Both stand, with one stated rule between them: a row's own argument holds, and the open-time one aims only the rows that name none.

**Why it was left.** One way would be simpler, but the open-time argument aims every row, and a workspace tab's menu mixes rows aimed at the tab with rows run with nothing (`Members(WorkspaceTab, argument = id)` beside `Members(WorkspaceSwitch)`).  Moving every site to the open-time form needs a way for a row to say whether it takes the menu's argument, which is a change to `CommandMenuRow` and to three surfaces outside the Parameters panel.

**The Parameters panel's half (your call, 2026-11-22: not sure yet).** `ParameterMenus.kt` builds command rows two ways.  The Control submenus come from the registry through `rememberCommandMenuFor`; Toggle Repeat comes from `ToggleRepeatEntry`, a hand-rolled row factory that holds the command, its title, the registry, and the keymap.  A slider row's Toggle Repeat could be one more row of the same arrangement (`CommandMenuRow.Single("parameter.toggleRepeat")` beside `Family(ParameterControl)`), which would leave `ToggleRepeatEntry` for the pad's per-axis labels alone.  It would revisit the REPEAT-3 choice of `commandMenuItem` rows for Toggle Repeat.  Separately, `rowMenus` travels down the row composables beside `createMenuItems`; both are the panel's share of every row's menu and could be one holder.

**Fix options.** (1) Give `CommandMenuRow.Members` and `Family` a flag for "takes the menu's argument", drop the row-level `argument`, and move the three other surfaces to `rememberCommandMenuFor`, hoisting the workspace tabs' menu out of the per-tab loop.  (2) Leave the two forms as they are and only fold the slider's Toggle Repeat into the arrangement.

## A circle stroke previews drawables alone (found 2026-12-01)

**What.** In Object mode, and while bones are posed, a Circle Select stroke shows nothing on a warp's lattice or on a bone until the button is released.  The stroke's working selection is whole (it holds the lattices and bones it has painted), but the preview it publishes is narrowed to drawables: `ObjectGizmoSelection.kt` passes `previewStroke = { stroke -> session.setPreviewSelection(stroke?.selectedDrawableIds()) }`, the latch is typed `StateFlow<Set<DrawableId>?>` (`SessionToolLatches.previewSelection`), and its one reader is the drawable tint (`selectionTintOf`).  The deformer overlay's roles come from the committed `session.selection` alone (`publishDeformerOverlay`), so they change on release.

**Why it showed now.** It is older than BONE-1: the narrowing has been there since at least 2026-09-30, and by the same code a warp painted in Object mode with its row on does not preview either (read from the code, not watched).  Bone posing made it plain, because there a stroke takes bones alone and the tint is off outside Object mode, so nothing on screen answers the brush.  The Edit overlay's stroke is not affected: it previews its whole `MeshSelection` (`setMeshPreviewSelection`).  A box applies on release in every mode, so it has no preview to miss.

**Fix options.** Carry the stroke's targets, not its drawable ids: widen the latch to the stroke's `Selection` (or its target set), keep `selectionTintOf` reading the drawables out of it, and add the latch to `publishDeformerOverlay`'s `combine` so a painted lattice or bone takes the Selected role while the stroke is live, with no Active one, as the tint does.  About five files across `:edit` and `:ui`, plus a case in `BoneSelectionGestureTest` and one in `DeformerOverlayPublishTest`.  It is the selection half of the note below.

## Display code reads the committed value where a live one exists (found 2026-12-01)

**Status, 2026-12-03 (BONE-2f).** Options 1 and 4 below are done, and option 3 is not taken (skeleton-system.md, D29).  Every Transform row and the sidebar's Vertex / Median panel now measure where the viewport shows the rig: the live pose, the session's unkeyed forms, and, for the rows, a running gesture's previewed forms (`rememberShownPlacement`, `rememberShownPose`, and `rememberShownEditStage` in `org.umamo.ui.model`), and `umamo:no-committed-pose-in-display` reports a display package that reads the session's pose itself.  Still open: option 2 (the shown selection, the note above), and the two rows of the table that have no channel in the composition: an Object-mode drag of a drawable, and a preview model.  An Edit-mode drag of a bone's points or a lattice's moves the sidebar's panel and not the Properties rows, which read no element positions.  The text below is as found, for the record.

**What.** Scrubbing a parameter moves the viewport every frame, but the Transform rows in Properties and in the sidebar's Item tab (a bone's Head, Tail, Angle, and Scale, and equally a drawable's, a warp's, and a part's Position and Size) hold their numbers until the release.  They resolve through `rememberShownPose` (`ObjectTabSections.kt`), which collects `session.pose`, and a scrub never touches `session.pose` until it commits: that is what keeps a drag to one undo step.  The live pose is in `LiveParams` (`viewport/LiveParams.kt`), reachable from a composition as `LocalLiveParams.current?.observedValues`.  Older than BONE-1 (the helper has read the session since at least 2026-10-27, SIDE-3); the bone rows inherited it.

**The same panel already does it both ways.** The keyed rows (opacity, colors, the lattice key state) resolve through a private `displayPose()` in `KeyedFieldResolve.kt`, which reads the live pose and falls back to the committed one, and its docblock names this exact disagreement as what it exists to prevent.  The Transform rows were written against the session directly.

**Every live value has its own channel, and each reader opts in by hand.**  As read in the code on 2026-12-01:

| In flight                                                              | Where it lives                                                           | Who shows it live                                                                                                                                                                                 | Who shows the committed value instead                                                                                                                                                |
| ---------------------------------------------------------------------- | ------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| The pose, during a slider or playhead scrub                            | `LiveParams.values`, mirrored as snapshot state                          | the renderer; the Parameters area (`ParameterPoseState`); the Keyform Sheet playhead; Properties' keyed rows (`displayPose`); the lattice cage publisher (`snapshotFlow { liveParams.observed }`) | Properties' and the sidebar's Transform rows (`rememberShownPose`, five call sites); the sidebar's Vertex / Median panel and the Edit overlay's capture (`rememberElementEditStage`) |
| A preview model, during a Properties field scrub or a UV modal gesture | `PuppetRenderSync.preview`                                               | the renderer; the UV editor (`preview ?: committedModel`, one site)                                                                                                                               | every other panel, which reads `LocalPuppet`                                                                                                                                         |
| Element positions, during a 2D Edit or Pose modal transform            | `LiveMeshPreview` (`LocalLiveMeshPreview`)                               | the renderer; the sidebar's Vertex / Median panel; the lattice cage                                                                                                                               | everything else                                                                                                                                                                      |
| An Object-mode modal transform                                         | nowhere in the composition: `service::setModel` straight to the renderer | the renderer                                                                                                                                                                                      | Properties' Transform rows for the moved drawable or warp (read from the code, not watched)                                                                                          |
| A circle stroke                                                        | `previewSelection` (drawables) and `meshPreviewSelection`                | the tint; the Edit cage                                                                                                                                                                           | the deformer overlay (the note above), the Outliner                                                                                                                                  |

So a new display reader written the natural way, against the session's flows, is silently a frame-of-commit behind, and nothing fails.  That has now happened three times: the Transform rows, the median panel's stage, and the deformer overlay.

**Why one backing for everything is the wrong shape.** The channels are separate for cost, not by accident.  A model published to `LocalPuppet` runs every reader of it, which is why it is published once per commit and never per frame, and `LiveMeshPreview` exists, by its own docblock, so a positions-only drag does not recompose the UV areas every frame the way `PuppetRenderSync.preview` would.  A single store that made every reader live would bring those costs back.  The values split three ways: small maps and sets (the pose, a stroke's targets), which are cheap to observe everywhere; a whole preview model, which must stay opt-in; and a modal gesture's geometry, which already has its narrow channel.

**Options.**
1. One "shown pose" for display code.  Lift `displayPose()` out of `KeyedFieldResolve.kt` as the function every display reader uses (pinned in Edit mode, else the live pose, else the committed one), and have `rememberShownPose` and `rememberElementEditStage` call it.  That one change makes every Transform row and the median panel follow a scrub.  Small.  The cost to check first: a part's row re-measures every drawable it holds for each new pose (`partWorldBounds`), which is per frame once the pose is live; a bone's and a drawable's are cheap.
2. The same for the selection: a "shown selection" that is the stroke while one is live and the committed one otherwise, read by the tint and by the deformer overlay.  This is the fix in the note above.
3. Read the frame instead of re-evaluating it.  The deformer layer and every deformer pick already read what the renderer evaluated for the pose it drew (`deformerWorldPoints`, `deformerWorldExtent`).  A small per-frame readout of the shown item's placement, published by the service, would follow ANY gesture (a scrub, a modal transform, a field scrub) with no reader knowing which one is running, at the price of a cross-thread publication and a frame of latency.  This is the "automatic" answer, and it is the larger piece.  BONE-2 needs something like it anyway: R on a bone should move its Head, Tail, and Angle numbers while the gesture runs.
4. A ktlint rule beside the other `umamo:` architecture rules, reporting `session.pose` collected inside the display packages (`org.umamo.ui.properties`, `org.umamo.ui.sidebar`), so the fourth reader cannot repeat it.

**Suggested order.** 1 and 2 as a small fix whenever wanted; 3 weighed in BONE-2's planning session, where its first real client is; 4 after 1, when the rule has nothing left to report.
