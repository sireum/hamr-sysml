// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2018 IncQuery Labs Ltd.
 * Copyright (c) 2019-2025 Model Driven Solutions, Inc.
 * Copyright (c) 2023 Mgnite Inc.
 * Copyright (c) 2026 Obeo
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the Eclipse Public License as published by
 * the Eclipse Foundation, version 2 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * Eclipse Public License for more details.
 *
 * You should have received a copy of the Eclipse Public License
 * along with this program.  If not, see <https://www.eclipse.org/legal/epl-2.0/>.
 *
 * @license EPL-2.0 <http://spdx.org/licenses/EPL-2.0>
 *
 * Translated to Slang and changed from the SysML v2 Pilot Implementation, release 2026-10, by HAMR's
 * KerML/SysML front end: from org.omg.sysml.logic/.../util/ElementUtil.java ((c) 2019, 2020, 2022, 2024, 2025
 * Model Driven Solutions, Inc., 2023 Mgnite Inc., 2026 Obeo): escapeString, escapeName, isIdentifier,
 * GLOBAL_SCOPE_SYMBOL, isGlobalScopeSymbol, parseQualifiedName, toQualifiedNameString; from
 * org.omg.kerml.xtext/.../naming: QualifiedNameUtil ((c) 2025 Model Driven Solutions, Inc.),
 * KerMLQualifiedNameConverter ((c) 2018 IncQuery Labs Ltd., 2019, 2021 Model Driven Solutions, Inc.) and
 * KerMLQualifiedNameProvider ((c) 2020, 2023 Model Driven Solutions, Inc.), with how Xtext's
 * DefaultDeclarativeQualifiedNameProvider computes a qualified name from the name attribute (Eclipse Xtext,
 * Eclipse Public License 2.0). Changed: a qualified name is a datatype (QName); elements are read through
 * HAMR's Model.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.{Model, Value}
import org.sireum.hamr.sysml.pilot.build.PostProcessors
import org.sireum.hamr.sysml.pilot.metamodel.Feat

/** A qualified name: its segments, unescaped. global says that the first segment is the global scope symbol as
  * parseQualifiedName adds it for a leading "$::" (the pilot tells it from a written '$' by reference identity). */
@datatype class QName(val segments: ISZ[String], val global: B) {

  @strictpure def segmentCount: Z = segments.size

  @strictpure def isEmpty: B = segments.isEmpty

  @strictpure def firstSegment: String = segments(0)

  @strictpure def lastSegment: String = segments(segments.size - 1)

  /** QualifiedName.skipFirst (the result is not global). */
  @strictpure def skipFirst(n: Z): QName = QName(ops.ISZOps(segments).slice(n, segments.size), F)

  @strictpure def skipLast(n: Z): QName = QName(ops.ISZOps(segments).slice(0, segments.size - n), global)

  @strictpure def append(segment: String): QName = QName(segments :+ segment, global)

  @strictpure def appendAll(q: QName): QName = QName(segments ++ q.segments, global)

  /** QualifiedName.startsWith (segment by segment, case sensitive). */
  @pure def startsWith(prefix: QName): B = {
    if (prefix.segments.size > segments.size) {
      return F
    }
    for (i <- prefix.segments.indices if prefix.segments(i) != segments(i)) {
      return F
    }
    return T
  }

  /** startsWith(prefix.append(name)), without making that name: its last segment compared first. */
  @pure def startsWithAppended(prefix: QName, name: String): B = {
    val n = prefix.segments.size
    if (n + 1 > segments.size || segments(n) != name) {
      return F
    }
    for (i <- 0 until n if prefix.segments(i) != segments(i)) {
      return F
    }
    return T
  }
}

object Names {

  val GLOBAL_SCOPE_SYMBOL: String = "$"

  @strictpure def qname(segments: ISZ[String]): QName = QName(segments, F)

  /** ElementUtil.escapeString: \b \t \n \f \r " ' \ escaped with a backslash. */
  @pure def escapeString(str: String): String = {
    val cs = conversions.String.toCis(str)
    var size: Z = 0
    for (c <- cs) {
      size = size + (if (isEscaped(c)) 2 else 1)
    }
    if (size == cs.size) {
      return str
    }
    val r = MSZ.create(size, ' ')
    var k: Z = 0
    for (c <- cs) {
      if (isEscaped(c)) {
        r(k) = '\\'
        r(k + 1) = if (c == '\b') 'b' else if (c == '\t') 't' else if (c == '\n') 'n' else if (c == '\f') 'f'
          else if (c == '\r') 'r' else c
        k = k + 2
      } else {
        r(k) = c
        k = k + 1
      }
    }
    return conversions.String.fromCms(r)
  }

  @strictpure def isEscaped(c: C): B =
    c == '\b' || c == '\t' || c == '\n' || c == '\f' || c == '\r' || c == '"' || c == '\'' || c == '\\'

  /** ElementUtil.isIdentifier: [a-zA-Z_]\w* */
  @pure def isIdentifier(name: String): B = {
    val cs = conversions.String.toCis(name)
    if (cs.isEmpty || !(isLetter(cs(0)) || cs(0) == '_')) {
      return F
    }
    for (c <- cs if !(isLetter(c) || c == '_' || ('0' <= c && c <= '9'))) {
      return F
    }
    return T
  }

  @strictpure def isLetter(c: C): B = ('a' <= c && c <= 'z') || ('A' <= c && c <= 'Z')

  /** ElementUtil.escapeName: a name as written in a qualified name: quoted and escaped unless an identifier, empty,
    * or the global scope symbol (isGlobalSymbol: the pilot tells the symbol parseQualifiedName adds from a written
    * '$' by reference identity). */
  @pure def escapeName(name: String, isGlobalSymbol: B): String = {
    return if (name.size == 0 || isIdentifier(name) || isGlobalSymbol) name else st"'${escapeString(name)}'".render
  }

  /** ElementUtil.parseQualifiedName: the segments of a qualified name as written, separated by :: outside quotes,
    * each unescaped (ElementUtil.unescapeString); a leading $ (as in $::) is the global scope symbol. */
  @pure def parseQualifiedName(text: String): QName = {
    val cs = conversions.String.toCis(text)
    val n = cs.size
    var segments = ISZ[String]()
    var global = F
    var i: Z = 0
    var j: Z = 0
    var isDelimitable = T
    if (n > 0 && cs(0) == '$') {
      segments = segments :+ GLOBAL_SCOPE_SYMBOL
      global = T
      i = 3
      j = 3
    }
    while (j < n) {
      val c = cs(j)
      if (isDelimitable && c == ':') {
        if (j + 1 < n && cs(j + 1) == ':') {
          segments = segments :+ PostProcessors.unescapeString(conversions.String.fromCis(ops.ISZOps(cs).slice(i, j)))
          i = j + 2
          j = i - 1
        }
      } else if (c == '\'') {
        isDelimitable = !isDelimitable
      } else if (c == '\\') {
        j = j + 1
      }
      j = j + 1
    }
    if (i < n && j <= n) {
      segments = segments :+ PostProcessors.unescapeString(conversions.String.fromCis(ops.ISZOps(cs).slice(i, j)))
    }
    return QName(segments, global)
  }

  /** ElementUtil.toQualifiedNameString (QualifiedNameUtil.toQualifiedNameString): the segments escaped
    * (escapeName), joined by ::. */
  @pure def toQualifiedNameString(q: QName): String = {
    return st"${(for (i <- q.segments.indices) yield escapeName(q.segments(i), i == 0 && q.global), "::")}".render
  }

  /** KerMLQualifiedNameConverter.toQualifiedName: without a final ::, parsed. Halts on an empty name, as the pilot's
    * precondition fails. */
  @pure def toQualifiedName(text: String): QName = {
    val t: String = if (ops.StringOps(text).endsWith("::")) ops.StringOps(text).substring(0, text.size - 2) else text
    if (t.size == 0) {
      halt("Qualified name cannot be empty")
    }
    return parseQualifiedName(t)
  }

  /** SysMLQualifiedNameConverter.toQualifiedName (the converter of SysML resources): a name written with ~ (a
    * conjugated port definition) is the name without it, then the last segment with it (~P::Q is P, Q, ~Q: the
    * conjugated port definition Q owns). */
  @pure def toQualifiedNameSysML(text: String): QName = {
    val cs = conversions.String.toCis(text)
    if (cs.nonEmpty && cs(0) == '~') {
      // String.trim: characters up to U+0020 at both ends
      var b: Z = 1
      var e = cs.size
      while (b < e && cs(b) <= ' ') {
        b = b + 1
      }
      while (e > b && cs(e - 1) <= ' ') {
        e = e - 1
      }
      val q = toQualifiedName(conversions.String.fromCis(ops.ISZOps(cs).slice(b, e)))
      return q.append(st"~${q.lastSegment}".render)
    }
    return toQualifiedName(text)
  }

  /** QualifiedNameUtil.isGlobalScopeQualification */
  @strictpure def isGlobalScopeQualification(q: QName): B = q.global && q.segmentCount > 0

  /** QualifiedNameUtil.getNonGlobalQualifiedName */
  @strictpure def getNonGlobalQualifiedName(q: QName): QName = if (isGlobalScopeQualification(q)) q.skipFirst(1) else q

  /** KerMLQualifiedNameProvider.getFullyQualifiedName (with Xtext's DefaultDeclarativeQualifiedNameProvider): an
    * element's declared name appended to the qualified name of its nearest container that has one; none if it has
    * no declared name. (The provider quotes and escapes the name for the converter, which gives it back as one
    * segment: the declared name itself.) */
  @pure def fullyQualifiedName(md: Model, g: Z): Option[QName] = {
    val name: String = md.value(g, Feat.Element_declaredName) match {
      case Some(v: Value.Str) => v.value
      case _ => return None()
    }
    var c = md.containerOf(g)
    while (c >= 0) {
      fullyQualifiedName(md, c) match {
        case Some(q) => return Some(q.append(name))
        case _ =>
      }
      c = md.containerOf(c)
    }
    return Some(qname(ISZ(name)))
  }
}
