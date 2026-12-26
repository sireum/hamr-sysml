// #Sireum
package org.sireum.hamr.sysml.air

import org.sireum._
import org.sireum.U64._
import org.sireum.message.{DocInfo, PosInfo, Position, Reporter}
import org.sireum.hamr.sysml.kerml.model.{Ref, Value}
import org.sireum.hamr.sysml.pilot.metamodel.{Cls, Feat, Metamodel}
import org.sireum.hamr.sysml.pilot.resolve.{Names, Resolver}

/** The diagnostics bridge from the ported resolver to HAMR's messages (phase 3, step 3): what resolution of a file
  * leaves unresolved, as the pilot's linker reports it, with positions computed as the parser computes them. */
object Diagnostics {

  /** The message kind of a reference left unresolved. */
  val linkerKind: String = "SysMLv2Linker"

  /** The message kind of what the resolver met but could not do. */
  val resolverKind: String = "SysMLv2Resolver"

  /** The position of the text at offset, of length length, in the file whose content docInfo describes (both count
    * code points, as the parser's and the element model's offsets do), or None if offset is negative (not written). */
  @pure def position(docInfo: DocInfo, offset: Z, length: Z): Option[Position] = {
    if (offset < 0) {
      return None()
    }
    val len: Z = if (length < 0) 0 else length
    return Some(PosInfo(docInfo, (conversions.Z.toU64(offset) << u64"32") | conversions.Z.toU64(len)))
  }

  /** The pilot linker's message for a reference to an element of class cls written as spelling (Xtext's
    * LinkingDiagnosticMessageProvider: "Couldn't resolve reference to <the reference's type> '<the text>'."). */
  @strictpure def unresolvedMessage(cls: String, spelling: String): String =
    st"Couldn't resolve reference to $cls '$spelling'.".render

  /** Reports, as errors, the references written in r.md's file k that are left unresolved (Resolver.Failed): each at
    * the reference's position in the file, whose content is content, worded as the pilot's linker words it (the class
    * is the referencing feature's type). Returns how many were reported. Read right after r.resolveFile(k): the
    * resolution of another file clears its own failed references only. */
  def reportUnresolved(r: Resolver, k: Z, content: String, reporter: Reporter): Z = {
    // r.md is read in place: Model is a record, which a local val would copy
    val file = r.md.files(k)
    val docInfo = DocInfo.createFromCis(Some(file.uri), conversions.String.toCis(content))
    val start = r.md.refStart(k)
    var count: Z = 0
    for (n <- start until r.md.refStart(k + 1) if r.links(n) == Resolver.Failed) {
      r.md.ref(n) match {
        case ref: Ref.Name =>
          val local = n - start
          val cls = Metamodel.table.classes(Metamodel.table.features(r.md.refFeatureOf(n)).typ).name
          val posOpt = position(docInfo, conversions.S32.toZ(file.refOffset(local)), conversions.S32.toZ(file.refLength(local)))
          reporter.error(posOpt, linkerKind, unresolvedMessage(cls, ref.spelling))
          count = count + 1
        case _ =>
      }
    }
    return count
  }

  /** g's declared name, if it has one. */
  @pure def declaredName(r: Resolver, g: Z): Option[String] = {
    r.md.value(g, Feat.Element_declaredName) match {
      case Some(v: Value.Str) => return Some(v.value)
      case _ => return None()
    }
  }

  /** g's qualified name as the pilot writes one (each segment escaped, Names.escapeName), from the declared names of g
    * and the namespaces containing it up to the file's root namespace; None if one of them has no name. */
  @pure def qualifiedName(r: Resolver, g: Z): Option[String] = {
    var segments = ISZ[String]()
    var e = g
    while (r.md.containerOf(e) >= 0) {
      if (e == g || Metamodel.table.isSubclass(r.md.classOf(e), Cls.Namespace)) {
        declaredName(r, e) match {
          case Some(name) => segments = Names.escapeName(name, F) +: segments
          case _ => return None()
        }
      }
      e = r.md.containerOf(e)
    }
    return Some(st"${(segments, "::")}".render)
  }

  /** D6's fix for a usage named like its type (F5: `part producer_p_p1: producer_p_p1;`): for each typing in r.md's
    * file k (whose content is content) whose type is the feature it types, a warning at the type's name, naming the fix
    * (qualify the type's name; with the qualified name as the example when the file has exactly one classifier of that
    * name). The type's name is looked up from inside the usage's owner, where the nearest such name is the usage itself,
    * so the usage has no definition and references through it fail. The typed feature is the typing's typedFeature
    * (an explicit `typing a : a;` is owned by a membership), else its container. Returns how many were reported. */
  def reportSelfTyped(r: Resolver, k: Z, content: String, reporter: Reporter): Z = {
    val file = r.md.files(k)
    val docInfo = DocInfo.createFromCis(Some(file.uri), conversions.String.toCis(content))
    val start = r.md.refStart(k)
    var count: Z = 0
    for (g <- r.md.fileStart(k) until r.md.fileStart(k + 1) if Metamodel.table.isSubclass(r.md.classOf(g), Cls.FeatureTyping)) {
      val c = r.md.classOf(g)
      // FeatureTyping's type and typedFeature redefine Specialization's general and specific: stored where c stores them
      val typed = r.md.refNumbers(g, Metamodel.table.storedFeature(c, Feat.FeatureTyping_typedFeature))
      val f: Z = if (typed.nonEmpty && r.links(typed(0)) >= 0) r.links(typed(0)) else r.md.containerOf(g)
      for (n <- r.md.refNumbers(g, Metamodel.table.storedFeature(c, Feat.FeatureTyping_type))
           if f >= 0 && r.links(n) == f && start <= n && n < r.md.refStart(k + 1)) {
        val name: String = declaredName(r, f).getOrElse("")
        var candidates = ISZ[Z]()
        for (d <- r.md.fileStart(k) until r.md.fileStart(k + 1) if d != f &&
             Metamodel.table.isSubclass(r.md.classOf(d), Cls.Classifier) && declaredName(r, d) == Some(name)) {
          candidates = candidates :+ d
        }
        val example: String = if (candidates.size == 1) {
          qualifiedName(r, candidates(0)) match {
            case Some(q) => st" (for example $q)".render
            case _ => ""
          }
        } else {
          ""
        }
        val local = n - start
        reporter.warn(
          position(docInfo, conversions.S32.toZ(file.refOffset(local)), conversions.S32.toZ(file.refLength(local))),
          linkerKind,
          st"'$name' is typed by itself: a usage named like its type finds itself when its type's name is looked up from inside its owner, so it has no definition and references through it fail; qualify the type's name$example.".render)
        count = count + 1
      }
    }
    return count
  }
}
