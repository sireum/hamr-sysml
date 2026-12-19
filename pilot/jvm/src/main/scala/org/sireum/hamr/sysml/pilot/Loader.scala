// #Sireum
// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot

import org.sireum._
import org.sireum.message.{Message, Reporter}
import org.sireum.hamr.sysml.kerml.Parser
import org.sireum.hamr.sysml.kerml.model.{ElementFile, FileCache}
import org.sireum.hamr.sysml.pilot.build.Builder

/** Loads KerML and SysML files as the pilot loads them, before anything is resolved: parsed, built and
  * post-processed, the files in parallel, and each content once (FileCache). */
object Loader {

  /** A file to load: its URI, its content, and whether it is SysML (else KerML). */
  @datatype class Input(val uri: String, val content: String, val isSysML: B)

  /** A loaded file: its elements, unless it has errors, and its messages. */
  @datatype class Loaded(val fileOpt: Option[ElementFile], val messages: ISZ[Message])

  /** Loads one file. */
  def load(input: Input): Loaded = {
    val reporter = Reporter.create
    Parser.parse(Some(input.uri), input.content, input.isSysML, reporter) match {
      case Some(tree) if !reporter.hasError =>
        val file = Builder.load(uri = input.uri, content = input.content, tree = tree, isSysML = input.isSysML,
          reporter = reporter)
        return Loaded(if (reporter.hasError) None() else Some(file), reporter.messages)
      case _ => return Loaded(None(), reporter.messages)
    }
  }

  /** Loads files, in the order given: those whose content the cache has from it; the others in parallel (on
    * cores cores at most, the largest first), each content once, which the cache then keeps if it loaded without
    * any message. A content that gave messages is loaded again for each of its other URIs, since messages name
    * their file. */
  def loadAll(cache: FileCache, inputs: ISZ[Input], cores: Z): ISZ[Loaded] = {
    val results = MSZ.create[Option[Loaded]](inputs.size, None())
    var misses = ISZ[Z]() // the first input of each content the cache does not have
    var firstOf = HashMap.empty[(B, String), Z]
    var copies = ISZ[Z]() // inputs whose content is a miss's
    for (i <- inputs.indices) {
      val in = inputs(i)
      cache.get(in.isSysML, in.content, in.uri) match {
        case Some(f) => results(i) = Some(Loaded(Some(f), ISZ()))
        case _ =>
          if (firstOf.contains((in.isSysML, in.content))) {
            copies = copies :+ i
          } else {
            firstOf = firstOf + (in.isSysML, in.content) ~> i
            misses = misses :+ i
          }
      }
    }
    // the largest first, so that a few large files do not end up in one task at the end (the time of a file
    // grows with its size)
    misses = ops.ISZOps(misses).sortWith((i: Z, j: Z) => inputs(i).content.size > inputs(j).content.size)
    val loaded = ops.ISZOps(misses).mParMapCores((i: Z) => load(inputs(i)), cores)
    for (k <- misses.indices) {
      val (i, r) = (misses(k), loaded(k))
      results(i) = Some(r)
      r.fileOpt match {
        case Some(f) if r.messages.isEmpty => cache.put(inputs(i).isSysML, inputs(i).content, f)
        case _ =>
      }
    }
    for (i <- copies) {
      val in = inputs(i)
      cache.get(in.isSysML, in.content, in.uri) match {
        case Some(f) => results(i) = Some(Loaded(Some(f), ISZ()))
        case _ => results(i) = Some(load(in))
      }
    }
    val r: ISZ[Option[Loaded]] = results.toIS
    return for (x <- r) yield x.get
  }
}
