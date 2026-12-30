---
trigger: always_on
---

## Code style

ktlint enforces much of this: its standard rules plus Umamo's own rule set in `gradle/ktlint-rules`.  `./gradlew ktlintFormat` applies whatever can be fixed mechanically; the rest is yours to follow by hand.

- **Indentation: tabs** (`.editorconfig`; ktlint follows it).  US English spelling: "Color", not "Colour".
- **Naming:** `lowerCamelCase` functions and values, `PascalCase` types.  Names are verbose and descriptive: `bitFlip`, never `bf`.  No single-letter names: not for loop counters (`pageIndex`, not `i`), not for dimensions (`width`, `height`), and not for local aliases (`backend`, not `b`).  An unambiguous abbreviation is fine (`rect`).  Permitted short names are `x`, `y`, `z` and `u`, `v` for coordinates, and `r`, `g`, `b` for color channels when the enclosing name disambiguates them (`rgbToHsv(r, g, b)`); alpha is written out as `alpha`.  A single letter is also right where it is the notation of a formula the code implements (the operands of `a * b + c * d`, a spec's own symbol): mark that function with `@Suppress("ktlint:umamo:no-single-letter-name")`.  The `umamo:no-single-letter-name` ktlint rule reports every other one; it cannot rename.
- **World axes names:** Uses the same convention as Blender.  Right-handed and Z up, and the 2D viewport is the front facing view: X+ right, Z+ up, and Y+ pointing into the screen.  The camera sits on the −Y side looking along +Y and a positive depth is away from the viewer.  A name that says it is world space therefore calls its vertical axis Z (`worldOriginZ`, `screenToWorldZ`), never `worldY`.  Space-agnostic math (`[x, y]` arrays, `MeshBounds`, GLSL `vec2`), canvas / screen / UV / NDC names, and the deform eval's pre-negation space keep y.
- **Braces** are mandatory on every statement `if`, `else if`, and `else`, single-statement bodies included, with the body on its own line.  A value `if` (`val side = if (…) … else …`) keeps its one-line form.  Enforced by the `umamo:statement-if-braces` ktlint rule, which `ktlintFormat` applies.
- **Blank lines around control flow:** a blank line goes before and after every statement-level `if`, `when`, `for`, `while`, `do`-`while`, and `try` block, and before every `return`, `throw`, `break`, and `continue`, in lambda bodies too, except where the statement opens or closes its block.  Comment lines above a statement belong to it, so the blank line goes above them.  A value `if`/`when` and a jump inside an expression (`?: return`) are part of their statement, not blocks.  Enforced by the `umamo:blank-line-around-control-flow` ktlint rule; `ktlintFormat` inserts whatever is missing.
- **Imports:** a class is imported, never written out with its package where it is used (`PipelineBlend`, not `org.umamo.render.device.PipelineBlend`), in code and in a docblock tag's type alike.  When two classes share a name, import one under an alias.  The `umamo:no-fully-qualified-name` ktlint rule reports them; it cannot fix them, since an import changes what every other use of that name in the file means.
- **Top-level properties come first:** below the imports and any file comment, above the first class, object, or function.  An extension or getter-only property is code and stays beside what it extends.  Enforced by the `umamo:top-level-properties-first` ktlint rule, which `ktlintFormat` applies.
- Model format versions and deformer kinds as **sealed classes or enums** and match exhaustively, so the compiler enforces coverage.  No accidental nullability.
- Prefer `expect`/`actual` over `if (platform)` for desktop/Android splits.
- **Format-citation discipline:** any code reading or writing a format field cites the spec location, e.g. `// CMO3: <className> field <name>` or `// MOC3 v4 §3.2 @ +0x18`.  Every byte stays traceable to the docs, which protects the clean-room story.

### Comments and docblocks

- Comments are in English and say why, not what.  Comment non-obvious logic.
- The `comment-cleanup` skill (`.agents/skills/comment-cleanup/SKILL.md`) is the reference for what a comment must not be: stale, a plan or phase label, a bug's discovery story, a comparison to an unrelated tool, or a docblock that narrates the body instead of stating its purpose.  Write to that standard, and run the skill over a branch before it merges.  The one form of these a tool can see, a `docs/plan` path in a comment, is reported by the `umamo:no-plan-citation` ktlint rule.
- Oxford comma, and two spaces after a period that ends a sentence.  The `umamo:comment-sentence-spacing` ktlint rule adds the second space, which `ktlintFormat` applies.  It skips abbreviations, initials, and list numbers so that it never widens a gap that is not a sentence break, which means a break it cannot be sure of is still yours to space.
- No Markdown bold or italics in comments or docblocks.  Purely visual formatting (spaces, line breaks, indentation, lists) is fine.  Enforced by the `umamo:no-comment-emphasis` ktlint rule, which `ktlintFormat` applies.
- **Every function gets exactly one docblock**, PHPDoc-style: open with `/**`, start every interior line with ` * `, close with ` */`, indented with tabs.  Reserve `/**` for documentation and use `/* */` for inline notes.
- An override needs a docblock only when it does something its original's docblock does not already say; a short, self-explanatory override goes without.  Test sources are not required to carry docblocks.  The `umamo:function-docblock` ktlint rule holds the rest: every named function outside test sources that is not an override, local functions included.
- Structure: a one-line summary, then optionally a blank ` *` line and a longer description, then the tags.  Tag order is `@param` (one per parameter, in signature order, written `@param Type name description`), `@return` (omitted for `Unit`), then `@note` / `@warning` / `@see` / `@pre` / `@post` as needed.  A function type is written `Function`.
- The `umamo:docblock-tags` ktlint rule holds a docblock's tags to its signature, and a `@param` or `@return` to a description after its type and name; it reports and cannot fix, since a missing tag needs a written description.  Test sources are the one exception to the full tag block: a test docblock may be a summary alone, but the tags it does have must match the signature (`umamo_docblock_tags_mode` in `.editorconfig`).
- **Docblock column alignment:** align the type, name, and description columns of `@param` tags with each other and `@property` tags with each other, with a single space after the tag keyword; leave `@return` separate, and keep a single space before a description that opens with a Markdown link (`[...]`).  A wrapped description, of any tag, continues in the column it starts in on the line above.  Enforced by the `umamo:docblock-tag-alignment` ktlint rule, which `ktlintFormat` applies.

```kotlin
/**
 * Maps a screen pixel y back to world space.
 *
 * @param Float          screenY        The screen y in pixels.
 * @param ViewportCamera camera         The projecting camera.
 * @param Int            viewportHeight The viewport height in pixels.
 * @return Float The world-space z (up).
 */
fun screenToWorldZ(screenY: Float, camera: ViewportCamera, viewportHeight: Int): Float
```
