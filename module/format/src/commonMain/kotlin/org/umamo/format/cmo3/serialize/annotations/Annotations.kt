package org.umamo.format.cmo3.serialize.annotations

/**
 * Marks a property as serialized; [readOnly] flags values the editor UI treats as read-only.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Serializer mechanics</a>
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Serialize(val readOnly: Boolean = false)

/** Excludes a property from serialization. */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
public annotation class DontSerialize

/**
 * Skips a property when its value equals the class's default-instance value.
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
public annotation class DontSerializeIfDefault

/**
 * Suppresses serialization of the superclass as a nested `<super>` element.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class SuppressSerializeSuperClass

/**
 * Pins the serialized element tag for a class and optionally the `<?version tag:version?>` PI.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Serializer mechanics</a>
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
public annotation class SerialTag(val tag: String, val version: Int = -1)

/**
 * Serializes a property as an XML attribute on its owning element instead of a child element.
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Serializer mechanics</a>
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
public annotation class SerialAttribute(val name: String = "")

/**
 * Overrides the serialized field name (xs.n) for a child-element property when it differs from the
 * Kotlin property name - e.g. an on-disk name that is not a legal Kotlin identifier (`parameters.keys`).
 *
 * @see <a href="https://docs.umamo.org/format/CMO3.md">CMO3.md §3 Serializer mechanics</a>
 */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
public annotation class SerialName(val name: String)