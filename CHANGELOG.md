# Changelog

All notable changes to Umamo will be documented in this file.

Umamo is early alpha.

(Unreleased changes)

### Added
* Bones: Rotation deformers are now bones with a head, tail, and length.  They can be seen, selected, and edited in the 2D Viewport.
* Bones: Add Angle Parameter gives each selected bone a parameter that already has -45 to 45 degrees keyed.
* Bones: Add Bone places a new bone at the center of the selection or at the 2D cursor.
* Bones: Auto-Name Left/Right and Flip Left/Right name the selected bones by which side they are on.
* Bones: Edit Mode edits the head and tail of a bone at rest.  Extrude(E) pulls a new bone out of either end.
* Bones: Envelopes set the area around a bone that Bind with Envelope Weights gives weight to.  Alt+S scales the radius and Ctrl+Alt+S scales the falloff in Edit Mode.
* Bones: Object Mode can now grab, rotate, scale, and duplicate whole bones.
* Bones: Pose Mode can now grab, rotate, and scale bones and key them to parameters.  Insert Key by Type(K) has a new Bone choice.
* Brushes: New Grab Brush that works similar to the Grab command with proportional editing turned on.
* Brushes: New Push Brush that pushes elements in line with the brush stroke.
* Brushes: New Relax Brush that straightens out the elements.
* Brushes: New Pinch Brush that pulls elements towards the middle like a singularity.
* Brushes: Last Used Brush(D) to pick up the last used brush and Brushes(Alt+D) to open a pie menu to select a brush.
* Clipboard: Copied objects, keys, and vertices can be pasted in another Umamo instance or after a system restart.
* Default Forms: Drawable meshes and warp deformer lattices now store a default form that can be set and then reset back to.
* Default Forms: Drawables meshes can also be reset to the UV mesh shape.
* Edit Mode: Copy(Ctrl+C) and Paste(Ctrl+V) for the vertices, edges, and faces of a mesh.
* Edit Mode: Copy(Ctrl+C) and Paste(Ctrl+V) for bones.
* Format: CMO3 import and export now handle loose edges that are not part of a face.
* Format: UMA now stores loose edges that are not part of a face.
* Format: CMO3 and MOC3 import now reads Cubism skinning back into a single mesh with bone weights instead of separate meshes held together with glue.
* Format: CMO3 and MOC3 export now shows a notice when bone weights or bone envelopes can not be written exactly.
* Keyform Sheet: Cut(Ctrl+X), Copy(Ctrl+C), and Paste(Ctrl+V) for keys.
* Keyform Sheet: The ruler is now always shown and can be dragged to move the playhead.
* Keyform Sheet: Pasting keys now scrolls the sheet to them.
* Keyform Sheet: New search field in the header to filter by object or track name.
* Keymap: The Cubism preset now has Shift+D for Duplicate.
* MIDI: MIDI controllers can now be used as an input device.  This is off by default and can be turned on in Settings -> MIDI.
* MIDI: Buttons and pads can be bound to commands in the Keybindings settings alongside keyboard shortcuts.
* MIDI: Knobs, sliders, and relative encoders can move parameters through 20 controller slots.
* Object Mode: Add(Shift+A) opens a pie menu to add a bone or a warp deformer.
* Object Mode: Cut(Ctrl+X), Copy(Ctrl+C), and Paste(Ctrl+V) for drawables, parts, bones, and warp deformers.
* Object Mode: Delete(X) deletes the selected drawables, bones, and warp deformers while keeping anything under them in place.
* Object Mode: Set Parent and Clear Parent move the selected objects under the active deformer, or out to the root, while keeping them in place.
* Operation Strip: Added an option for faces pasted into another mesh to be added or to replace.
* Operation Strip: To Shape now has a "Start From" option to have the shape operation start from the default form or the current shape.
* Operation Strip: Pasted keys can be moved to their original values, scaled to the range of the parameter, or replace the keys between them.
* Outliner: New Expand Hierarchy and Collapse Hierarchy commands context menu.
* Properties: The position, length, angle, and scale of a bone can now be edited.  These were read-only for rotation deformers.
* Properties: New Vertex Groups section for drawables and Envelope section for bones on the Data tab.
* Settings: New settings:
	* Colors: Bone section under Deformers with idle, selected, active, unkeyed, hovered, and envelope colors.
	* Colors: Zero Weights color under Mesh Editing.
	* Interface: Restored number pad ordinal number for pie menus with a new option to choose between sequential or ordinal.
	* MIDI: New MIDI controller input settings.
	* Viewport: Scale Steps with Zoom: Scale the zoom percentage based on the current zoom level.
* Sidebar: New Vertex Weights panel to edit, copy, and normalize the weights of the active vertex in Edit Mode.
* UI: Viewport Overlays has new Bones, Bone Envelopes, Vertex Group Weights, and Weight Limit Warnings toggles.
* UV Editor: The toolbar is now available in the UV Editor as well.
* UV Editor: Box Select and Circle Select now work in Object Mode.
* Vertex Weights: Drawables can now be weighted to multiple bones and warp deformers.
* Vertex Weights: Selecting drawables and bones then using Parent(Ctrl+P) binds them with automatic weights, envelope weights, or empty groups.
* Vertex Weights: Vertex groups can be edited by hand in Edit Mode from the Properties panel or the Vertex Groups(Ctrl+G) pie menu.  Groups can be locked and weights can be normalized automatically.
* Vertex Weights: Weight tools for Automatic from Bones, Normalize, Normalize All, Invert, Clean, Quantize, Levels, Smooth, and Limit Total.

### Changed
* Edit Mode: Clicking on another mesh being edited now makes it the active item, so the Properties panel and Sidebar follow it.
* Edit Mode: Commands that do not apply to what is being edited, such as merging the points of a lattice, are now grayed out instead of showing a notice.
* Format: (BREAKING CHANGE) UMA now stores the length of each bone.  Files saved in 0.6.0 and earlier that contain rotation deformers will not load in 0.7.0 and later.
* Keymap: Ctrl+P in the default preset is now Parent instead of the command palette.  The command palette is still on Space.  The Cubism preset keeps Ctrl+P for the command palette.
* Language: Rotation deformers are now called bones in the interface.
* Language: Commands that make something new now say Add instead of Create, such as Add Warp Deformer.
* Object Mode: Duplicate(Shift+D) now copies a selected part together with the parts and drawables in it.
* Object Mode: Duplicating a copy now counts up from its number, so a copy of Hair.001 is Hair.002 instead of Hair.001.001.
* Object Mode: Duplicating a mask together with what it clips now clips the copies with the copied mask instead of the original mask.
* Object Mode: Duplicating meshes that are glued together now glues the copies to each other.
* Object Mode: Grabbing, rotating, or scaling an object is now refused with a notice while a deformer above it is holding an unkeyed pose, since the object would land in the wrong place.
* Object Mode: Selection to Cursor, Selection to Active, and Selection to Grid now move every selected object to its own target, including objects inside of another selected object.
* Operation Strip: Add Warp Deformer, Subdivide Lattice, and To Shape now start from the last used settings.
* Outliner: The menu of a selected row now acts on every selected row instead of only the one clicked.  This applies to Select Hierarchy, Toggle Visibility, Toggle Selectability, Delete, and Delete Hierarchy.
* Outliner: When opening a context menu on a row it now outlines it.
* Outliner: The Armature row is now named Deformers.  Armature is being reused for a future bone only skeleton feature.
* Parameters: Long parameter names now stay on one line and end in an ellipsis.
* Pose Mode: Opacity, Colors, and All in the Insert Key by Type(K) pie menu have moved over by one to make room for Bone.
* Properties, Sidebar: The Transform values now update live while scrubbing a parameter or dragging an object.
* UI: Circle Select now highlights warp deformers while painting over them instead of only after releasing.
* UI: The new Brush Tool backend introduces the concept of picking up and putting down brushes.  This has a slight mechanic change for Box Select and Circle Select to standardize functionality.
* UI: Pressing the shortcut or toolbar button for Box Select or Circle Select now picks up and puts down those brushes.
* UI: The Toolbar, Sidebar, and Operation Strip can now be used while Box Select or Circle Select are active.
* UI: Shift+Wheel now zooms while Box Select or Circle Select are active.
* UI: Circle Select now remembers its size in new documents and after a restart.
* UI: The Deformers viewport overlay is now named Warp Deformers.
* UI: The vertex dots on meshes and lattices now shrink when zoomed out so that they no longer cover up the lines.

### Fixed
* Edit Mode: Duplicate(Shift+D) no longer copies faces that are not selected, such as the whole triangle when only two of its edges are.
* Edit Mode: Duplicate(Shift+D) now copies selected edges that are not part of a selected face, instead of only their vertices.
* Edit Mode: Connect(J) now leaves an edge along the whole cut, including where it crosses empty space.
* Edit Mode: Merging vertices no longer disconnects the far corner of a face that collapses.
* Edit Mode: Merge at Last no longer merges at the wrong vertex when more than one mesh is being edited.
* Format: CMO3 and MOC3 export no longer writes a period in the IDs of duplicated objects.
* Format: When relinking artwork on an opened CMO3 and then reloading it will no longer refer to the original artwork tile.
* Format: CMO3 export no longer writes a broken deform path after the vertices of its mesh were changed.
* Format: CMO3 export no longer leaves a glue behind in the file after one of its meshes was deleted.
* Format: CMO3 export no longer leaves a glue without a part after deleting the part that held it.  This could crash the Cubism 5.4 editor when opening the file.
* Format: CMO3 export now updates which part a drawable or part belongs to after it is moved, and writes it for parts created in Umamo.
* Format: CMO3 import and export now keep the IDs of glues.
* Format: MOC3 export for Cubism 4.2 and later no longer writes files that the runtime rejects.  This happened with puppets that had no blend shapes and in Cubism 5.3 with puppets that had no isolated parts.
* Keyform Sheet: When using box select across the same object on two axes on a linked parameter it now selects the correct keys.
* Keyform Sheet: Deleting every key of a warp deformer or bone now removes them all and leaves it unkeyed.
* Keyform Sheet: Deleting every key on one parameter of an object keyed on two or more now leaves it as it is at the default value of that parameter.
* Keyform Sheet: The playhead now follows a change to the default value of a parameter that has not been moved yet.
* Object Mode: Rotating and scaling around the Active Element now works when the active object is inside of another selected object.
* Outliner: Add Bone and Add Warp Deformer will now act on the clicked row or the selection.
* Outliner: Dragging a warp deformer under a scaled rotation deformer no longer resizes the rotation deformers inside of it.
* Outliner: Undo and redo no longer scroll the list when the selected row is already in view.
* Parameters: Undoing the first change to a newly added parameter now moves its slider back.
* Pose Mode: Finishing a transform where it started no longer marks the lattice as having an unkeyed pose.
* Renderer: Meshes with very many vertices could stop rendering their keyforms and blendshapes.
* Sources: Reloading, relinking, or importing artwork after undoing the same action earlier no longer writes an UMA file with the first instance of the artwork from before the undo.
* Sources: When reloading after deleting artwork now properly saves the deleted version instead.
* Sources: Importing or reloading artwork in a CMO3 whose artwork was never packed no longer garbles the texture atlas and the MOC3 export.
* UI: Circle Select could skip objects and elements when moving too fast, especially on slower computers.
* UI: Clicking into a number field and leaving it without typing anything no longer rounds the value.
* UI: Edits made while quitting waits for an export to finish are no longer lost without asking to save them.
* UI: Remove buttons in the Masked By list are no longer covered by the scrollbar.
* UI: The status bar no longer counts a triangle as selected when only two of its edges are.
* UI: Tooltips no longer block the first click on a control underneath them.
* UI: Undo(Ctrl+Z) during a grab, rotate, or scale now cancels it instead of locking it to the Z axis.
* UI: Toolbar buttons now only light in the area that the tool was activated.
* Viewport: The mesh overlay will no longer flicker when pasting vertices.
* Viewport: The Wireframe overlay now follows glued meshes.

## 0.6.0 - 2026-12-03

### Added
* Format: UMA now stores the depth of each warp lattice point so that the Depth Rotation and To Shape tools can understand 3D depth.
* Internationalization: 简体中文/Simplified Chinese and 繁體中文/Traditional Chinese are now available as partial translations.
* Internationalization: Bahasa Indonesia/Indonesian are now available thanks to Karkovb and ARS.
* Keyform Sheet, Parameters: Hold control while scrubbing to snap to keys.
* Keymap, UI: Hide Unselected(Shift+H) and Unhide All(Alt+H)
* Keymap: A command can now be bound to more than one shortcut.
* Operation Strip: Grabbing lattice points now has a Move Depth option.
* Outliner: Deformers now have a visibility toggle.
* Parameters: A parameter's context menu has a Control submenu to override the preference with a slider, dial, pad, or two dials.
* Parameters: Dragging a repeating parameter's slider or 2D pad past an end wraps the pointer around to the other end.
* Parameters: Each parameter can now hold a note and now handles the parameter description field from CMO3.
* Parameters: Repeating parameters have been implemented.
* Parameters: Repeating parameters show a circular dial and draw in their own accent color.
* Parameters: The 2D pad shows its parameters' keys as lines and pips, and holding control while dragging snaps to them.
* Pose Mode: 3D Depth Rotation - The ability to change the lattice surface shape between unchanged, flat, cylinder, or sphere.
* Pose Mode: 3D Depth Rotation - The ability to set the Y axis depth forwards or backwards to set the Y origin of a warp lattice rotation.
* Pose Mode: To Shape (Cylinder) and To Shape (Sphere) commands to bend a warp deformer lattice into those respective shapes.
* Properties: Add context menus to relation pickers(Masked By, Parent Deformer, Parent Part).
* Properties: Parent Deformer relation picker can now pick from deformers in the 2D Viewport and the Outliner.
* Settings: Keybindings interface has be revamped with categories and search.
* Sidebar: The Item -> Transform section now has a Depth field for the selected lattice points.
* UI: New Select menu and context menu with Select All of Type and Invert Selection of Type.
* UI: The command palette now shows each command's icon beside its name.
* UI: The status bar now shows a progress bar while CMO3 and MOC3 export.
* UI: Viewport Overlays has a new Lattice section with Dim Back-Facing and Back-Facing Opacity to dim the back sides of the lattice to indicate which cells are facing away.
* UI: When opening, saving, importing, or exporting the cursor will now show a busy hourglass.

### Changed
* Internationalization: 한국어/Korean translation has been updated.
* Keyform Sheet: A collapsed group's summary mark is drawn half filled when only some of the keys under it are selected.
* Keymap: (BREAKING CHANGE) Custom keybindings are now stored per command.  Keybindings customized in 0.5.0 and earlier are reset to the preset and need to be set again.
* Parameters: Scrubbing a parameter's number field now previews the pose live.
* Settings: Removed the unused Off-key colors from Colors -> Mesh Editing.
* Settings: The settings interface design has been overhauled with the current UI kit design system along with adding tooltip descriptions.
* UI: Clicking the decrease and increase chevrons on a number input now changes by a tenth of a step.
* UI: Dragging a workspace tab now slides the other tabs aside to show where it will land.
* UI: Menu bar entries and command buttons are now grayed out exactly when their command is unavailable, such as Import -> Artwork with a MOC3 open.
* UI: Pie menus now place their choices clockwise from West in numerical order.  This is so that the numberic input choice stays in the same place on every pie menu to build up visual memory.
* UI: Rename Workspace, Duplicate Workspace, and Delete Workspace are now in the Command Registry.
* UI: Scrubbing a number input now scales properly with movement distances.
* UI: The Snap pie and the 2D Viewport context menu's Snap submenu now list the snaps in the same order as the header's Snap menu.
* UI: Undo and Redo are no longer listed in the command palette while there is nothing to undo or redo.

### Fixed
* File: Opening the application with a supplied file no longer fails to show a notice if the file is damaged.
* Format: CMO3 exports now write the EditorEdition as 15.  This stops the Cubism editor from saying that CMO3 files exported from Umamo were created in the free version of the Cubism Editor.
* Format: CMO3 and MOC3 import no longer loops forever during keyform grid compaction.  https://github.com/umamoorg/umamo/issues/332
* Format: CMO3 export now writes a deformer's visibility.
* Format: MOC3 export now handles sorting empty parts into their correct positions.  https://github.com/umamoorg/umamo/issues/415
* Format: MOC3 export now shows a notice when a keyed channel or an object's keyforms have to be written as a constant.
* Format: MOC3 export now writes each part's draw order range across all of its children's keyforms.  https://github.com/umamoorg/umamo/issues/331
* Keyform Sheet: Box selecting over a collapsed group's summary mark now selects the keys under it.
* Keyform Sheet: Zooming or panning the sheet in the middle of a scrub or a key drag no longer drops the gesture.
* Keymap: PrimaryModifer+Q(Ctrl+Q on Linux, Cmd+Q on MacOS) now closes the application.
* MacOS: The 1x1 offscreen render context window no longer steals input focus and file operations.  This fixes files not opening when Umamo is already open and being able to quit from the MacOS Dock.
* Runtime: 25% to 100% performance increase when inserting keys with withKeyInserted by calling isDense later on.  https://github.com/umamoorg/umamo/issues/416
* UI: Buttons inside a text field, such as a search field's clear button, now show the arrow pointer instead of the text cursor.
* UI: Clicking a menu bar entry, dropdown, or select field again while its menu is open now closes the menu instead of reopening it.
* UI: Workspace tabs can no longer be dragged outside of the workspace tab strip.

## 0.5.0 - 2026-11-07

### Added
* Internationalization: Initial Français/French translation.  Thank you to skueee(Robin Brams) for the translation.
* Keyform Sheet: Every row that holds an unkeyed edit shows an orange pending circle.
* Keyform Sheet: Insert Key by Type (K) opens a pie to key a posed warp's lattice, opacity, colors, or all of them.
* Mesh: Generate Mesh from Art(Shift+M) builds a new mesh from the art's opaque pixels for the selected drawables.
* Mesh: Generate Quad Mesh replaces a mesh with a quad around its art and any glued vertices.
* Pose Mode: A new editor mode (Ctrl+Tab, or the 2D Viewport's mode menu) for shaping a warp's lattice and keying them to parameters.
* Pose Mode: Alt+Q over overlapping lattices opens the overlap picker to choose the warp to pose.
* Properties: Warp deformer Data Tab.
* Runtime Target: New Ayagami (Cubism 5.3 Equivalent) target for Ayagami's Cubism 5.3 / MOC3 v6 build.
* Settings: New settings:
	* Colors: Deformers section with lattice idle, selected, active, unkeyed, and hovered colors.
	* Import: Initial Mesh and Mesh Generation Presets
	* Viewport: Default toolbar and sidebar visibility
	* Viewport: UV Grid Scale, UV Grid Subdivisions
* UI: Inverse Square and Random falloff curves added to proportional editing.
* UI: Right-clicking in the 2D Viewport opens a context menu of the current mode's common commands.
* UI: Snap is now available in the UV Editor, including Object Mode.
* UI: The status bar now shows a progress bar while a document opens, artwork is added or reloaded, meshes are generated, or the atlas is packed.
* UI: The viewport sidebar is now actually built and functional.
* UI: Viewport Overlays has a new Show Overlays toggle and dropdown at the end of the 2D Viewport and UV Editor headers to toggle viewport overlays.  The choices are saved per document.
* UI: Viewport Overlays have been expanded with additional controls.  Grid scale and subdivisions, wireframe opacity and culling, selection tint, and warp lattices.
* Warp Deformers: Create Warp Deformer wraps the selected drawables or parts in a new warp.
* Warp Deformers: Edit Mode now edits a warp's rest lattice.
* Warp Deformers: Object Mode can now grab, rotate, scale, and duplicate whole warps.
* Warp Deformers: Warp deformers can now be seen, selected, and edited in the 2D Viewport.

### Changed
* Diagnostics: If the CLI can't find the MOC3's cdi3.json sidecar it will print a warning.
* Diagnostics: The `--puppet` `dump` flag now prints the parameter panel's group tree and linked parameters.
* Format: (BREAKING CHANGE) UMA now stores two position arrays, local and world, for meshes.  Files saved before 0.5.0 will not load in 0.5.0 and later.
* Keyform Sheet: Keys can no longer be inserted, removed, or moved in Edit Mode.
* Language: Menus, dialogs, and notices now say Puppet (UMA, CMO3, or MOC3), Artwork (PSD, CLIP, or KRA), and File consistently, in English and Japanese.  This replaces "document" and "model" and matches the standardization done to the user manual.
* Mesh: Layers added from artwork now start with a mesh generated from their art instead of a quad.
* Runtime Target: The existing Ayagami (Cubism 5.0 Equivalent) target has been renamed from ayagami to ayagami50.
* Source Artwork: Adding artwork to a document created from an imported MOC3 is now refused and instructs the user to export a CMO3 to be able to import artwork.
* Splash Screen: New splash screen art by RAHIBIZ.
* UI: The 2D Viewport's mode DropdownChip is now pinned instead of collapsing into the more chip.
* UI: The Properties panel's Object and Data tabs show the active item when several are selected and keep showing the last active item after a deselect.
* UI: Key bindings can now use the literal Control key, separate from the primary modifier(Command on macOS).

### Fixed
* Format: CMO3 export no longer duplicates mirrored meshes imported from a MOC3.
* Format: CMO3 export no longer warns that a glue could not be exported when the meshes on both sides of it were remeshed.
* Format: CMO3 export that lacked parameter groups would export with the root missing all parameters which would break subsequent imports.
* Format: CMO3 export writes a part keyform's opacity even when it is empty.
* Format: MOC3 export now refuses to export an art mesh with more than 65,536 vertices instead of writing wrapped triangle indices.
* Outliner, Parameters: Dropping a row on the lower edge of the row directly above it no longer sends it to the end of its list instead of leaving it in place.
* UI: Escape and the keyboard shortcuts no longer stop working after a number field inside Preferences is confirmed with Enter.
* UI: The tooltip could sometimes block clicking when it overflowed from its default position.
* UI: Turning on proportional editing from the UV Editor's operation strip no longer resets the 2D Viewport's proportional radius to its default.
* Viewport: Glue stays welded after its meshes are regenerated, keyed, or re-parented, and deleting a glued drawable no longer leaves a stray weld on other glue.
* Viewport: Source artwork too large for the GPU's maximum texture size is scaled down instead of failing to upload.

## 0.4.0 - 2026-10-02

NOTE: Going forward the `-dev` suffix will be dropped for production releases due to a build script change.

### Added
* Format: New native UMA file format!
* Format: A UMA document remembers each panel's open branches, filters, tab, and the UV Editor's texture choice, per area.
* Format: A UMA document reopens to the pose, selection, mode, cursors, pivot and proportional editing settings, and each viewport's pan and zoom it was saved with.
* Format: The `.uma` file type is now declared for desktop packages and Android along with freedesktop files in the Linux build to register it per user.
* UI: Quick Setup splash screen: A new modal will open on first launch to quickly select basic settings.  Please enjoy my lovely artwork with care.
* UI: The unsaved-changes prompts when replacing a document or quitting now offer Save, Don’t Save, and Cancel.
* UI: Added save confirmation for dirty files when closing the application.
* UI: Opens to a new document by default with New and Open file menu operations available.
* UI: Can now drag and drop files on the window.  Model files are opened and artworkd is added to the open document.
* UI: When a text entry box is active the mouse cursor now displays the text entry cursor everywhere to indicate that text entry is currently active.
* UI: Previous Workspace and Next Workspace added to Workspace menu.
* UI: Add hover tooltips to the Properties area and Operation Strip.
* UI: At startup, if the memory configuration option is not set or if there is not enough system RAM, a notification will appear with instructions on how to fix it.  This appplies to JAR based distributions.
* UI: The text of an alert can now be selected and copied.
* UI: Update checking: Help -> Check for Updates - Also an opt-out update check on start up.
* Parameters: The parameters are now searchable.
* Source Artwork: The operation strip now offers to adjust the canvas placement of imported artwork to an existing document.  The alignment and offset can be changed.
* Source Artwork: Hovering a layer, art, or drawable row in the Sources panel previews its art.
* Source Artwork: A new Import preference shows the Sources panel's layer positions measured from the world axes instead of the art file's top-left corner.
* Export: Image export of the current 2D Viewport with options for transparent, solid, and grid backgrounds.
* Diagnostics: Desktop sessions now write out the log into the `umamo/logs` directory.
* Diagnostics: Help -> Open Log Folder opens the folder holding the session logs.
* Diagnostics: Starting the desktop app with `--self-check` runs a headless check of its Java runtime, native libraries, and file formats then prints the results, and exits.
* Packaging: Apple silicon Macs now have a `.dmg` and `.app` download, bundling Java 27.  Intel Macs will keep using the `.jar` for now.
* Packaging: A JAR started without a memory option restarts itself with room for up to half of the system RAM when Java's default would give Umamo less than 3 GB.
* Packaging: Installers are now built: MSI for Windows, DEB and an RPM for Linux, and DMG for MacOS ARM64.
* Packaging: MacOS ARM64 DMG/APP are now signed and notarized.
* Packaging: The Linux RPM and each release's `SHA256SUMS.txt` are signed with the Umamo release key and every release is now attested.

### Changed
* UI: The CTRL+O keybinding was changed to file open instead of import CMO3.
* UI: Add Artwork and Import Artwork have been standardized to just import and add artwork to the open document.
* UI: Confirmation dialogs now take arguments for button names and actions along with a new third button.
* UI: Clicking away from all text input fields should now commit the change.
* UI: Clicking away from all text input fields should now end text entry input preventing other inputs from being eaten.
* UI: The command palette now lists only the commands that apply to the editor area under the pointer.  For example, Mirror UVs no longer shows while editing a mesh in the 2D viewport.
* UI: The status bar's shortcut suggestions now follow the editor area under the pointer.  This is the first iteration of this feature and will be improved in the future.
* UI: The popup overlap picker now uses the drawable name with the part name in parenthesis.
* UI: Buttons now use the accent color when pressed.
* UI: Positions in the Properties panel are now measured from the world axes, and the Origin fields place those axes from the canvas's bottom-left corner.
* UI: Before the 2D cursor is placed, the 2D Cursor pivot now turns about the world origin, the same point the cursor snaps already used, instead of the selection's median.
* UI: Committing an edit now redraws only the panels and rows that show what changed.  Previously all spaces/areas would update.
* UV Editor: Clicking inside a UV island in Object mode now selects it even where its texture is transparent.  Where islands overlap, the one with visible art under the cursor still wins.
* UV Editor: Switching to another page or layer for the first time refits the camera then remembers the camera position from there on.
* UV Editor: Fit View now also frames meshes that sit past the edge of the atlas page.
* Texture Atlas: Repack Atlas is now available on CMO3 models saved with "Show source artwork" turned on.
* Packaging: The application now defaults to a maximum of 50% of system RAM instead.
* Packaging: The app starts Java with the options that keep newer Java versions from warning about native libraries and memory access.
* Import/Export: CMO3 and MOC3 no longer block the application process while processing.  New, save, and open document will be blocked while waiting for an export to finish.
* Parameters: Clicking a parameter's name now only opens or closes its range editor; it no longer selects the parameter.
* Parameters: In Edit Mode the parameter sliders now show the rest pose which matches the pose in edit mode.  The sliders return to their set positions after returning to object mode.
* Keyform Sheet: Insert Key and Delete Key in Edit Mode act at the rest pose shown in the viewport.
* Sources: Dropping art on a layer or a layer on art that row now expands to show what it is being dropped on.
* Sources: The list now has a vertical scroll bar.
* Sources: Checking whether artwork files are still on disk no longer runs on the UI thread.
* Outliner, Parameters, Sources: Dragging a row now redraws only the rows the drag touches.

### Fixed
* UI: Modal key ladder issue with escape closing the preferences window first instead of the confirmation dialog.
* UI: Dirty documents were obliterated when opening a new document since the dirty check was broken.
* UI: Panel state(open branches, filters, the UV Editor's texture choice) no longer resets when switching workspace tabs.
* UI: Pressing Escape while rebinding a key would close the preferences instead of just cancelling the rebind.
* UI: The keybindings editor's clear button no longer sits underneath the scrollbar.
* UI: Double-clicking a workspace tab after reordering the tabs now renames the tab that was clicked instead of the tab that used to be in that spot.
* UI: Keyboard shortcuts no longer stop working after an alert is dismissed with mouse input.
* UI: Changing the language no longer breaks hitting escape to close the settings.
* Source Artwork: Removed the singleton that could be accidentally be shared across documents.
* Format: An artwork file whose magic bytes are missing now routes to its reader by extension.
* Format: Performance optimizations for the PNG CODEC resulting in up to 50% less memory usage and up to 50% faster loads.
* Viewport: Camera fitting now falls back to the canvas bounds when there are no drawables.
* Viewport: Changing an area between the UV Editor and the 2D Viewport no longer leaves the previous editor's contents and camera behind.
* Outliner: A CTRL+Left Click or Shift+Left Click followed quickly by a plain click on the same row no longer opens rename.
* Outliner: Clicking a branch's arrow during a search no longer changes its saved fold.
* Outliner, Sources: The art thumbnail hover preview no longer flickers and blocks clicks when there is not enough room to the left or right.  It now falls back to anchoring to the pointer when it does not have enough room.
* Outliner: A selection made in the viewport is revealed again after picking a relation from a row or after clicking the row that was already active.
* Sources: While a search is running, accepting a proposal or relinking manually now moves every art bound to the lost layer, and clicking a layer selects every drawable over it, instead of only the ones the search lists.
* Sources: Accepting a proposal or dragging a layer onto art now binds by the same key strength(stable or by name) as when picking from the relink list.
* Sources: Clicking a row or its arrow during a search no longer changes its saved fold.
* Sources: Dropping art on a layer its file lists more than once now only opens the row the art lands on.
* Source Artwork: "Show source artwork" no longer draws layers misshaped, misplaced, and cut off on CMO3 models whose drawables use Cubism's reduced resolution texture copies.
* Source Artwork: Reloading or relinking a layer in a CMO3 whose drawables use Cubism's reduced resolution copies now points them at the new art on export, so Cubism shows the reloaded layer instead of the stale copy.
* Texture Atlas: Rebuilding the atlas after a reload, Replace Artwork, added artwork, or a repack no longer smears stretched pixels around art that touches the edge of its layer.
* Texture Atlas: CMO3 models saved in Cubism with "Show source artwork" turned on now load the texture atlas as the atlas pages instead of loading every individual layer as an atlas page.
* Viewport: Meshes that reach past the edge of their texture no longer smear the edge pixels across the overhang in the atlas display and clicking that overhang no longer selects the drawable.
* Import: A drawable, part, deformer, parameter, or parameter group saved with an empty name now shows its ID as its name.  This applies to CMO3, MOC3, and artwork imports.  This is to prevent situations where a blank name might result in a blank control surface that can't be edited.
* Export: A CMO3 or MOC3 export that runs out of memory or fails now shows an alert instead of a Java error that crashes the application.
* Export: Exporting a CMO3 from a MOC3 model now uses up to 30% less memory by reusing textures from memory instead of decoding the textures again from the source.
* Export: Exporting a CMO3 from a CMO3 model no longer changes the open document.
* Export: A CMO3 export of a CMO3 model now includes artwork reloaded with new pixels at the same size and position, instead of keeping the old pixels without a notice.
* Packaging: JAR releases no longer print native access warnings on Java 24 and newer, and runs the Java 25 code paths of its libraries on Java 25 and newer.
* Packaging: The Linux tarball's desktop entry now names Umamo's window class, so the desktop matches the running window to its menu entry and icon.
* Parameters: A parameter or group created while searching or filtering now shows so it can be named.
* Parameters: Clicking a group during a search no longer changes its saved fold.
* Parameters: Switching to Edit Mode during a slider drag now discards the drag.
* Parameters: A new, restored, or moved row at the top of the list is now fully visible.
* Keyform Sheet: Scrubbing a track or clicking a key in Edit Mode no longer changes the pose.
* Keyform Sheet: Clicking and dragging on an unselected key when there is an active selection now properly switches the selection.  Previously it would select it after the drag finished and create weird interactions when there were multiple keys selected.

## 0.3.0-dev - 2026-09-15

### Added
* Internationalization: Initial 한국어/Korean translation - Thank you to Nyaro for the translation.
* Export: Rework Cmo3AtlasUndedup to use the shared packer when exporting a fresh CMO3.
* Export: Generate layered art preview thumbnails for CMO3 export.
* Export: A document imported from source artwork(PSD, CLIP, or KRA) now writes its real layers and folders into the CMO3 instead of a synthesized stand-in, so the exported file reopens with every drawable's layer binding intact.
* Texture Authoring: The UV Editor now has object mode.  Click an UV island to select the drawable it belongs to, box select multiple, and Alt+Left=Click through overlapping islands, mirroring how object selection already works in the 2D viewport.
* Texture Authoring: A Texture Page selector in the UV Editor header lets you pin the view to a specific atlas page(with its dimensions and mesh count shown) instead of always following the current selection, plus new Next/Previous/Follow Selection commands for stepping through pages from anywhere.
* Texture Authoring: The UV Editor can now show and edit a drawable's mapping directly over its original source layer artwork instead of only the packed atlas page, with a searchable "Find by Artwork" picker to jump straight to a layer's drawable.  The cursor, pivot mode, snaps, and proportional editing all carry over to this view exactly as they work on the atlas page.
* Texture Authoring: A new "Show source artwork" document property switches the puppet between rendering from its packed texture atlas and rendering straight from each drawable's individual source layer, for checking the atlas mapping by eye before it's finalized.
* Texture Atlas: A new Repack Atlas command repacks every used piece of source artwork onto fresh atlas pages with Umamo's own packer.  Art that can't be packed, too large for a page, empty, or unreadable, cancels the whole repack with a report naming each piece.
* Texture Atlas: Exporting a CMO3 that has been converted from a MOC3 and then had its atlass repacked should now write a fully consistent CMO3.  Repacked layers should now properly target the renumbered pages.
* Texture Authoring: Turning on "Show source artwork" for a document whose artwork can't actually be displayed(nothing recoverable, or none of it decodes) now shows a notice instead of silently showing from the atlas instead.
* UI: A new Operation Strip modal will appear after the last operation in the focused 2D or UV viewport to make adjustments.
* Texture Atlas: Artwork placed on an atlas page can now be Grabbed, Rotated, and Scaled directly in the UV Editor's object mode, exactly like moving objects in the viewport.  Moving a piece of art carries every drawable mapped to it along with it and the page recomposes around the new arrangement.  Overlapping or off-page placements are flagged with an exact warning based on the art's actual painted pixels and mesh coverage, not just a bounding box.
* Texture Atlas: Placed artwork can now be pinned(P / Alt+P in the UV Editor's object mode, or the Data > Texture panel's checkbox) to protect it from being moved.  Pinned art is left alone by a hand Grab/Rotate/Scale(which refuses with a clear message if every selected tile is pinned) and by Repack Atlas, whose settings strip has a Keep Pinned Tiles option to override that for a single run.  Pinned-tile and warning highlight colors are now configurable in Settings > Colors.
* Texture Atlas: Repack Atlas's options(Max Page Size, rotation, gutter, extrusion, Alpha Threshold, and the square/power-of-two/shrink-to-fit flags) can now be adjusted after it runs from a small settings strip in the corner of the viewport or UV editor(or F9), which re-runs the repack instantly from where it started instead of asking for them in a dialog up front.  Add Artwork, Reload, Match Automatically, and moving/rotating/scaling placed artwork get the same adjustable strip for their own settings(Alpha Threshold, Birth Mesh Margin, Match Threshold, and the move/rotate/scale amounts).
* Parameters: New default seed parameters are applied when import artwork for the first time.
* Source Artwork: A new Sources space lists every artwork file behind a document, each file's layers with a bound/bound-by-name/unbound status shown as a traffic-light colored icon, the tiles and drawables under each bound layer, and an Unbound Art group for anything left over, with a filter for Unbound, Missing, or Needs Review.
* Source Artwork: A new File > Import > Artwork… command opens a PSD, CLIP, or Krita(.kra)file, or a flat PNG/BMP/JPEG/WebP/TIFF, straight in as an editable rig.
* Source Artwork: An automatic birth mesh is created for every new drawable on a fresh import.
* Source Artwork: The Sources space's header Reload button re-reads every artwork file still present on disk and folds in whatever changed: a matched layer's tile gets the new pixels, an untouched area is simply re-cut from the new art, and a hand-edited mesh keeps its vertices and keeps sampling the same spot on the canvas.  A layer that's gone missing or been renamed is never silently dropped from the rig, it's left alone and flagged for review instead.  A CMO3-imported document can still relink and reload from its own original layers even when the source file isn't at its recorded path, or fails to read, by falling back to the layer images embedded in the CMO3 itself.
* Source Artwork: Artwork files can now be watched for changes for automatic reload or notify to reload(See: Setings -> Import).
* Source Artwork: A new Match Automatically command scores every layer that went missing from a reload against the rest of the file(by name, folder, position, size, and pixel content)and proposes a match right on its Sources row.

### Changed
* Texture Atlas: Where each piece of source artwork sits on the atlas is now part of the document rather than something re-derived every time it's opened, so it can be edited, undone, and written back out.
* MOC3 to CMO3 conversion: The stand-in source document rebuilt from a MOC3's atlas pages now also opens and renders correctly in the official Cubism Editor, including switching between its layered-art and texture-atlas display modes.  The export notice wording was updated to describe what's actually still lost this way(the layers are baked-atlas slices, not the original editable artwork) instead of claiming the file wouldn't render at all.
* Source Artwork: The Sources space's relink and file-action menus, and the UV Editor's "Find by Artwork" layer picker, were rebuilt on the app's standard menu component, gaining grouped section headings and a searchable filter for long lists.

### Fixed
* UV Editor: Committing an edit could report vertices nobody moved as changed, because the display round trip wasn't bit-exact; this triggered spurious weld-divergence warnings on mappings that were never touched.
* MOC3 to CMO3 conversion: Reimported drawables were bound to a duplicate of the atlas page resource instead of the shared one the editor itself writes, which made every one of them look never packed and draw the wrong crop in the source layer view.
* Opening a document while another was already open could, for one frame, pair the new document with the previous document's editing session, so an export, the File menu, or the atlas page resolver could briefly act on stale data.
* Texture Atlas: Repack Atlas could apply a stale pack if a mesh was edited while the repack was still computing; it now cancels instead.
* Keyboard shortcuts could stop responding after using a dropdown chip, checkbox, number field, or section header that then disappeared from the screen while it still held focus; these now properly release focus back to the application.
* CMO3 Export: An artwork-imported document's parameters weren't placed in the export's parameter group hierarchy, and any part, drawable, or deformer with no authored keyforms at all exported with a missing keyform grid, both of which the official Cubism Editor refuses to open.  Both are now written the way the editor expects.
* CMO3 Export: A CMO3-origin document's reloaded or newly added artwork kept the old pixels showing in the editor's layered-art view even after the texture atlas had already picked up the new art; it's now written into the document's own retained layer tree too, so both display modes match.


## 0.2.1-dev - 2026-08-11

### Added
* Diagnostic CLI: A new `:cli` module(`./gradlew :cli:run`) exposes headless `dump`, `convert`, `diff`, and `extract` for inspecting CMO3 and MOC3 files.
* MOC3 export: A new Export Options dialog for choosing MOC3 export granularity.
* History: The number of history steps is now configurable.
* Area Header Controls: Controls in area headers now overflow into a "...>" pop up instead of disappearing.

### Changed
* CMO3 import and export are now at beta level status.  Numerous bugs have been corrected especially on the export side.
* MOC3 import to CMO3 export conversion is now alpha level status.  Texture atlases are now automatically cut up into source artwork layers and the produced CMO3 now displays properly in the Cubism editor.  While a cut up texture atlas won't be original layered artwork quality this makes it easier to manually reconcile the source artwork layers and also get a functional CMO3.
* Deformers imported from a MOC, which never have a display name in the MOC3, are now labeled with the drawable they deform when that's unambiguous(e.g. "Warp40 (ArtMesh5)") instead of just the raw identifier.
* Export notices, the report shown after an import or export finishes, are now localized instead of always appearing in English.
* The pointer is now properly tracked across all hovered areas and the old "active area ID" was removed.  This fixes a lot of hotkey fighting between areas.
* Outliner: After searching then selecting an item in a collapsed branch, the branch is expanded with `revealTarget()` when clearing the search term.
* Viewport/UV HUD Overlay: Now shows the part, drawable, and deformer name in the upper left.

### Fixed
* Switch a part composite from isolated to anything else stops rendering composite effects.  Originally for Umamo it was intended that opacity could be applied to have a part and have it cascade down to drawables to make it quick to change the opacity of all drawables in a part.  However, reconciling Cubism behavior with Umamo desires would create too many problems.
* MOC3 export: Identifiers were being deduplicated before being truncated.  This means the truncated identifier could then immediately become a duplicate again.  Now they are truncated, deduplicated, and properly written into the MOC3 and sidecars.
* MOC3 export: Blend shape deltas under a deformer chain were computed in the wrong point space, looking up the entity's own space instead of its parent's, producing incorrect deltas for any blend shape nested under a deformer.
* MOC3 export no longer silently overwrites existing sidecar files(textures, model3.json, cdi3.json, and the rest) already present at the destination; it now warns and lists every file that would be overwritten before you confirm.
* Windows OS: Workaround for AWT not sending a resize event when cancelling a window resize on Windows causing the Compose around to be stuck at the wrong size until resizing without cancelling.
* Accessibility: Various semantics/contentDescription spots were fixed and visual tooltips added.


## 0.2.0-dev - 2026-08-03

### Added

* CMO3 export: Alpha level support of writing Cubism 5.4 compliant CMO3 files.
* MOC3 to CMO3 conversion: Development level support of writing Cubism 5.4 complient CMO3 files converted from MOC3.  Source artwork reconciliation is not implemented yet so converted files will not display textures in the official Cubism editor.
* New :interop module that serves as the import and exporting interoperability border between the :format and :runtime modules.
* Keyform Sheet: New editor area for editing key forms and blend shapes for all keyable properties.
* Document > Runtime Target selection: Can now select the runtime target for the puppet including Ayagami and Cubism 3.0 through 5.4.  Selecting a target will automatically hide features in the UI that are not available for that runtime.
* Right-click context menu(Cut/Copy/Paste/Select All) on text input fields throughout the UI.  This replaces the built-in Compose menu that was blocking some context menus.
* Viewport rendering settings: Super sampling options to toggle off for performance improvements.

### Changed

* Properties Panel: Expanded and updated for the Keyform Sheet.  Missing properties implemented and the ability to hover over a property then press a shortcut to key it was added.

### Fixed

* Dragging a panel splitter gutter no longer lags out and fails to work on slow systems.  This was due to an issue with how the movement input was accumulated.
* Dragging a panel splitter gutter only writes up the layout settings after a debounce period.


## 0.1.0-dev - 2026-07-27

### Added

* Properties panel: A new editable, tabbed panel(Document/Object/Data) replacing the old read-only Inspector, with a header search that filters down to matching rows and switches tabs automatically.  This brings in being able to edit many more puppet properties such as blend modes, alpha modes, compositing, and more.
* Logs panel: A new space showing the diagnostic output, color-coded by severity, with Copy to Clipboard and Export to File actions.
* Tagged releases: pushing a `vX.Y.Z` tag builds, tests, and publishes desktop artifacts for `linux-x64`, `linux-arm64`, `windows-x64`, `macos-arm64`, and `macos-x64` which are self contained application images with a bundled JRE plus a runnable uber jar per target.  Unsigned, no installer, no auto-update yet.  See [RELEASING.md](RELEASING.md).

### Changed

* Composite(part/group) rendering is faster: An isolated part whose blend is pose-identity Normal/Over over an all-Normal/Over subtree now draws inline instead of through its own offscreen layer, and each composite layer's clear/snapshot/draw is scissored to its subtree's posed bounds instead of the full viewport.
* Undo history entries for Grab/Scale/Rotate gestures are now labeled per domain and per operation(e.g. "Scale Vertices", "Rotate UVs", "Scale Objects") instead of collapsing to a generic "Move..." label regardless of what actually happened.
* The legacy "Add (Before 5.3)" / "Multiply (Before 5.3)" blend modes are relabeled "(Legacy)" and sorted to the bottom of the blend-mode picker; their properties no longer show the Alpha Blend field, which never applied to them.  They might be renamed again in the future.

### Fixed

* Deformer opacity and multiply/screen color keyforms are now applied and cascade down the deformer hierarchy, so keying a deformer's opacity to show/hide a subtree, or its tint color to color a group animates correctly instead of being ignored.
* CMO3 artwork that wasn't packed into a texture atlas rendered enlarged with its outer margin clipped because its UVs weren't remapped through the image's logical frame transform.
* The legacy "Add"/"Multiply" blend modes rendered with incorrect, non-premultiplied math whenever Alpha Blend was set to anything other than "Over".
* The "Out" alpha blend mode cut a hole in the wrong layer(source instead of destination) inverting the intended silhouette effect.
* Extended blend modes(Multiply, Screen, Overlay, etc.) mis-blended under Conjoint/Disjoint alpha blending because the blend mix weight ignored the selected alpha mode; unpremultiplied colors are now also clamped to avoid out of range artifacts.
* MOC3-imported drawables' multiply/screen tint keyforms were silently dropped when rest mesh geometry was rebased to canvas space.


## 2026-07-14 – 2026-07-20

### Added

* Source-art format support: readers for **BMP, JPEG, PNG, TIFF, and WebP**, alongside the existing PSD/CLIP/KRA support, broadening what art files Umamo can ingest.
* Alpha Shape Analysis: Pass that traces and simplifies the silhouette of a layer's alpha channel which is early groundwork toward automatic mesh generation from source art.
* MOC3 Import: Umamo can now load existing `.moc3` runtime files directly (not just `.cmo3` editor projects), converting them into an editable puppet.
* Blend Shape Support: Corrective blend shapes implemented end-to-end: decode/encode in the MOC3 format, CPU/GPU evaluation, and rendering, matching Cubism behavior.
* Offscreen/Composite Rendering: Parts can now render to an offscreen buffer and be composited with correct opacity and blend modes across nested groups, matching Cubism's part-level offscreen drawing feature in the viewport.
* Active/Selected object is now highlighted in a distinct color in the outliner and viewport.
* Snap radial(pie) menu for the UV Editor.

### Changed

* Rebuilt the renderer around a backend-neutral `RenderDevice` abstraction, splitting the previously monolithic GL renderer into focused pieces (shaders, frame encoding, GPU resource handles). This lays groundwork for future Android (GLES) and macOS/iOS (Metal) rendering backends.
* Outliner row striping now fills top-to-bottom consistently.
* CI now runs GL rendering tests in a headless environment.

### Fixed

* MOC3 import: incorrect rotation-deformer scaling.
* Several CMO3 read/write round-trip issues.
* MacOS crash/blank-viewport bug caused by an incorrect GLFW library binding (community contribution from Giodotblue).