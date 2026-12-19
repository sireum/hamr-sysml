// #Sireum
/*****************************************************************************
 * SysML 2 Pilot Implementation
 * Copyright (c) 2024 Model Driven Solutions, Inc.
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
 * KerML/SysML front end: org.omg.kerml.xtext/.../library/LibraryIndex.java (containsNamespace, containsMember,
 * fromJson), LibraryNamespaces.java (canContainMember) and PrecalculatedLibraryIndexProvider.java (getIndexFor),
 * each (c) 2024 Model Driven Solutions, Inc. Changed: the index is read with Sireum's JSON parser; the provider's
 * singleton is the index given to canContainMember.
 *****************************************************************************/
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Model

/** A JSON value, enough to read .index.json. */
@datatype trait JsonValue

object JsonValue {
  @datatype class Obj(val fields: ISZ[(String, JsonValue)]) extends JsonValue
  @datatype class Arr(val elements: ISZ[JsonValue]) extends JsonValue
  @datatype class Str(val value: String) extends JsonValue
  @datatype class Other(val text: String) extends JsonValue
}

@datatype class JsonValueBinding() extends Json.JsonAstBinding[JsonValue] {
  @pure def toObject(fields: ISZ[(String, JsonValue)]): JsonValue = { return JsonValue.Obj(fields) }
  @pure def toArray(elements: ISZ[JsonValue]): JsonValue = { return JsonValue.Arr(elements) }
  @pure def toNumber(s: String): JsonValue = { return JsonValue.Other(s) }
  @pure def toString(s: String): JsonValue = { return JsonValue.Str(s) }
  @pure def toNull: JsonValue = { return JsonValue.Other("null") }
  @pure def toBoolean(b: B): JsonValue = { return JsonValue.Other(if (b) "true" else "false") }
  @pure def kind(o: JsonValue): Json.ValueKind.Type = {
    o match {
      case _: JsonValue.Obj => return Json.ValueKind.Object
      case _: JsonValue.Arr => return Json.ValueKind.Array
      case _: JsonValue.Str => return Json.ValueKind.String
      case o: JsonValue.Other =>
        return if (o.text == "null") Json.ValueKind.Null else if (o.text == "true") Json.ValueKind.True
          else if (o.text == "false") Json.ValueKind.False else Json.ValueKind.Number
    }
  }
  @pure def fromObject(o: JsonValue): ISZ[(String, JsonValue)] = { return o.asInstanceOf[JsonValue.Obj].fields }
  @pure def fromArray(o: JsonValue): ISZ[JsonValue] = { return o.asInstanceOf[JsonValue.Arr].elements }
  @pure def fromNumber(o: JsonValue): String = { return o.asInstanceOf[JsonValue.Other].text }
  @pure def fromString(o: JsonValue): String = { return o.asInstanceOf[JsonValue.Str].value }
  @pure def fromBoolean(o: JsonValue): B = { return o.asInstanceOf[JsonValue.Other].text == "true" }
}

object LibraryIndex {

  /** LibraryIndex.FILE_NAME */
  val fileName: String = ".index.json"

  /** PrecalculatedLibraryIndexProvider.LIBRARY_FOLDER */
  val libraryFolder: String = "sysml.library"

  val empty: LibraryIndex = LibraryIndex(HashMap.empty)

  /** LibraryIndex.fromJson: {"index": {namespace: [member names]}, ...}; None if the text is not such JSON. */
  @pure def fromJson(text: String): Option[LibraryIndex] = {
    Json.parseAst(JsonValueBinding(), text) match {
      case Either.Left(JsonValue.Obj(fields)) =>
        for (f <- fields if f._1 == "index") {
          f._2 match {
            case JsonValue.Obj(nss) =>
              var m = HashMap.empty[String, HashSet[String]]
              for (ns <- nss) {
                ns._2 match {
                  case JsonValue.Arr(names) =>
                    var s = HashSet.empty[String]
                    for (n <- names) {
                      n match {
                        case JsonValue.Str(v) => s = s + v
                        case _ => return None()
                      }
                    }
                    m = m + ns._1 ~> s
                  case _ => return None()
                }
              }
              return Some(LibraryIndex(m))
            case _ => return None()
          }
        }
        return None()
      case _ => return None()
    }
  }

  /** PrecalculatedLibraryIndexProvider.getIndexFor: whether a file's URI has a sysml.library segment (the index
    * applies to it). */
  @pure def appliesTo(uri: String): B = {
    for (s <- ops.StringOps(uri).split((c: C) => c == '/') if s == libraryFolder) {
      return T
    }
    return F
  }

  /** LibraryNamespaces.canContainMember: whether a search for memberQn (after prefix, the part already matched) in
    * namespace ns can find anything: always, unless ns is in a file the index applies to and the index lists ns
    * (by its qualified name) without memberQn's next segment. index is None when the index is disabled. */
  @pure def canContainMember(index: Option[LibraryIndex], md: Model, ns: Z, prefix: QName, memberQnOpt: Option[QName]): B = {
    val memberQn0: QName = memberQnOpt match {
      case Some(q) => q
      case _ => return T
    }
    val idx: LibraryIndex = index match {
      case Some(i) => i
      case _ => return T
    }
    val k = md.fileOf(ns)
    if (k < 0) {
      return T // no resource
    }
    if (!appliesTo(md.files(k).uri)) {
      return T // the empty index (LibraryIndex.EMPTY_INDEX) lists no namespace
    }
    val nsName: String = Names.fullyQualifiedName(md, ns) match {
      case Some(q) if !q.isEmpty => Names.toQualifiedNameString(q)
      case _ => return T
    }
    if (!idx.containsNamespace(nsName)) {
      return T
    }
    val memberQn: QName = if (memberQn0.startsWith(prefix)) memberQn0.skipFirst(prefix.segmentCount) else memberQn0
    return memberQn.isEmpty || idx.containsMember(nsName, memberQn.firstSegment)
  }
}

/** The library index: for each library namespace (by qualified name), the names of its members (member and
  * element names and short names), which lets a search skip a namespace that cannot have a name. */
@datatype class LibraryIndex(val index: HashMap[String, HashSet[String]]) {

  @pure def containsNamespace(namespace: String): B = {
    return index.contains(namespace)
  }

  @pure def containsMember(namespace: String, member: String): B = {
    index.get(namespace) match {
      case Some(s) => return s.contains(member)
      case _ => return F
    }
  }
}
