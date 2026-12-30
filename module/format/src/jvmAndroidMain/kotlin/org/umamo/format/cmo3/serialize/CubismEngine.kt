package org.umamo.format.cmo3.serialize

/**
 * Builds a [SerializeEngine] wired with all typed Cubism subsystems.  Unmodeled tags fall back to
 * [VerbatimNode] and are reported via [diagnostics].
 *
 * @param SerializeDiagnostics diagnostics Sink for unmodeled-tag reports (default no-op).
 * @return SerializeEngine The configured engine.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Payload: main.xml</a>
 */
public fun cubismEngine(diagnostics: SerializeDiagnostics = SerializeDiagnostics.None): SerializeEngine {
	val registry = SerializerRegistry()
	// Order is irrelevant (tag-keyed).
	registerIdentitySubsystem(registry) // *Guid + *Id
	registerValueTypeSubsystem(registry) // GVector2, CRect, CColor, CAffine
	registerMeshSubsystem(registry) // CoordType, PointInTriangle, PointOnCurve, MeshPointRef
	registerCustomSubsystem(registry) // <file> + attribute-serialized leaves + CModelSource root
	org.umamo.format.cmo3.serialize.gen.registerGeneratedSubsystem(registry) // bulk reflective (generated)

	return SerializeEngine(registry, diagnostics)
}