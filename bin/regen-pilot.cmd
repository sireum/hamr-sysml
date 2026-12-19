::/*#! 2> /dev/null                                 #
@ 2>/dev/null # 2>nul & echo off & goto BOF         #
if [ -z ${SIREUM_HOME} ]; then                      #
  echo "Please set SIREUM_HOME env var"             #
  exit -1                                           #
fi                                                  #
exec ${SIREUM_HOME}/bin/sireum slang run "$0" "$@"  #
:BOF
setlocal
if not defined SIREUM_HOME (
  echo Please set SIREUM_HOME env var
  exit /B -1
)
%SIREUM_HOME%\bin\sireum.bat slang run "%0" %*
exit /B %errorlevel%
::!#*/
// #Sireum

// Generates hamr-sysml-pilot's files from the pilot, at the release in hamr-sysml-kerml's Pilot.scala: from
// SysML.ecore and SysMLSwitch.java, Metamodel.scala (the class table with redefinitions, class and feature ids,
// enumeration literals, the EMF switch's order of cases) and
// Accessors.scala (typed accessors for each class's stored features); and Grammars.scala, the three Xtext
// grammars (KerMLExpressions, KerML, SysML) as they are, from which the element builder makes its tables.
// Classes are numbered so that a class comes after its superclasses (in the ecore's order otherwise), and
// features by owner, in the ecore's order. Stored features are those neither derived nor transient,
// without the container references (opposites of containments), which ElementFile keeps as each
// element's container.
//
// usage: bin/regen-pilot.cmd [<pilot checkout>]   (default: the files are downloaded from GitHub)

import org.sireum._

val home: Os.Path = Os.slashDir.up.canon
val pilotScala: Os.Path = home / "kerml" / "shared" / "src" / "main" / "scala" / "org" / "sireum" / "hamr" / "sysml" /
  "kerml" / "Pilot.scala"
val outDir: Os.Path = home / "pilot" / "shared" / "src" / "main" / "scala" / "org" / "sireum" / "hamr" / "sysml" /
  "pilot" / "metamodel"

def pilotRelease(): String = {
  val prefix = "val release: String = \""
  for (line <- pilotScala.readLines) {
    val l = ops.StringOps(line).trim
    if (ops.StringOps(l).startsWith(prefix)) {
      return ops.StringOps(l).substring(prefix.size, l.size - 1)
    }
  }
  halt(s"No release in $pilotScala")
}

val release: String = pilotRelease()

// ---------------------------------------------------------------- a small XML reader, enough for .ecore files

@datatype class XElem(val name: String, val attrs: ISZ[(String, String)], val children: ISZ[XElem]) {
  @pure def attr(n: String): Option[String] = {
    for (a <- attrs if a._1 == n) {
      return Some(a._2)
    }
    return None()
  }

  @pure def attrOr(n: String, d: String): String = {
    attr(n) match {
      case Some(v) => return v
      case _ => return d
    }
  }

  @pure def elems(n: String): ISZ[XElem] = {
    return for (c <- children if c.name == n) yield c
  }
}

@pure def hexValue(s: String): Z = {
  var v: Z = 0
  for (c <- conversions.String.toCis(s)) {
    val d: Z =
      if ('0' <= c && c <= '9') c.toZ - '0'.toZ
      else if ('a' <= c && c <= 'f') c.toZ - 'a'.toZ + 10
      else if ('A' <= c && c <= 'F') c.toZ - 'A'.toZ + 10
      else halt(s"not a hexadecimal digit: $c")
    v = v * 16 + d
  }
  return v
}

@record class XmlReader(val cs: ISZ[C], var i: Z) {

  def fail(msg: String): Unit = {
    halt(s"XML, at offset $i: $msg")
  }

  @pure def at(s: String): B = {
    val t = conversions.String.toCis(s)
    if (i + t.size > cs.size) {
      return F
    }
    for (k <- t.indices if cs(i + k) != t(k)) {
      return F
    }
    return T
  }

  def skipTo(s: String): Unit = {
    while (i < cs.size && !at(s)) {
      i = i + 1
    }
    if (i >= cs.size) {
      fail(s"no $s")
    }
    i = i + conversions.String.toCis(s).size
  }

  def skipSpace(): Unit = {
    while (i < cs.size && (cs(i) == ' ' || cs(i) == '\n' || cs(i) == '\r' || cs(i) == '\t')) {
      i = i + 1
    }
  }

  /** Skips spaces, comments and processing instructions. */
  def skipMisc(): Unit = {
    var more = T
    while (more) {
      skipSpace()
      if (at("<?")) {
        skipTo("?>")
      } else if (at("<!--")) {
        skipTo("-->")
      } else {
        more = F
      }
    }
  }

  def name(): String = {
    val b = i
    while (i < cs.size && cs(i) != ' ' && cs(i) != '\n' && cs(i) != '\r' && cs(i) != '\t' && cs(i) != '=' &&
      cs(i) != '>' && cs(i) != '/') {
      i = i + 1
    }
    if (i == b) {
      fail("name expected")
    }
    return conversions.String.fromCis(ops.ISZOps(cs).slice(b, i))
  }

  def attrValue(): String = {
    val q = cs(i)
    if (q != '"' && q != '\'') {
      fail("quote expected")
    }
    i = i + 1
    var r = ISZ[C]()
    while (i < cs.size && cs(i) != q) {
      if (cs(i) == '&') {
        val b = i
        while (i < cs.size && cs(i) != ';') {
          i = i + 1
        }
        val ent = conversions.String.fromCis(ops.ISZOps(cs).slice(b + 1, i))
        if (ent == "lt") {
          r = r :+ '<'
        } else if (ent == "gt") {
          r = r :+ '>'
        } else if (ent == "amp") {
          r = r :+ '&'
        } else if (ent == "quot") {
          r = r :+ '"'
        } else if (ent == "apos") {
          r = r :+ '\''
        } else if (ops.StringOps(ent).startsWith("#x")) {
          r = r :+ conversions.U32.toC(U32.fromZ(hexValue(ops.StringOps(ent).substring(2, ent.size))))
        } else if (ops.StringOps(ent).startsWith("#")) {
          r = r :+ conversions.U32.toC(U32.fromZ(Z(ops.StringOps(ent).substring(1, ent.size)).get))
        } else {
          fail(s"unknown entity &$ent;")
        }
      } else {
        r = r :+ cs(i)
      }
      i = i + 1
    }
    i = i + 1
    return conversions.String.fromCis(r)
  }

  def element(): XElem = {
    if (!at("<")) {
      fail("< expected")
    }
    i = i + 1
    val n = name()
    var attrs = ISZ[(String, String)]()
    skipSpace()
    while (!at(">") && !at("/>")) {
      val an = name()
      skipSpace()
      if (!at("=")) {
        fail("= expected")
      }
      i = i + 1
      skipSpace()
      attrs = attrs :+ ((an, attrValue()))
      skipSpace()
    }
    if (at("/>")) {
      i = i + 2
      return XElem(n, attrs, ISZ())
    }
    i = i + 1
    var children = ISZ[XElem]()
    var done = F
    while (!done) {
      while (i < cs.size && cs(i) != '<') {
        i = i + 1 // text is not needed
      }
      if (at("</")) {
        skipTo(">")
        done = T
      } else if (at("<!--")) {
        skipTo("-->")
      } else if (at("<![CDATA[")) {
        skipTo("]]>")
      } else {
        children = children :+ element()
      }
    }
    return XElem(n, attrs, children)
  }

  def document(): XElem = {
    skipMisc()
    return element()
  }
}

// ---------------------------------------------------------------- the metamodel

/** A file of the pilot at the release, from the checkout given or from GitHub. */
def pilotFile(path: String): String = {
  if (Os.cliArgs.nonEmpty) {
    return Os.path(s"${Os.cliArgs(0)}/$path").read
  }
  val url = s"https://raw.githubusercontent.com/Systems-Modeling/SysML-v2-Pilot-Implementation/$release/$path"
  val f = Os.temp()
  if (!f.downloadFrom(url)) {
    halt(s"Could not download $url")
  }
  val r = f.read
  f.remove()
  return r
}

val ecore: String = pilotFile("org.omg.sysml/model/SysML.ecore")

val doc: XElem = XmlReader(conversions.String.toCis(ecore), 0).document()
val xsiType: String = "xsi:type"
val eClasses: ISZ[XElem] = for (c <- doc.elems("eClassifiers") if c.attrOr(xsiType, "") == "ecore:EClass") yield c
val eEnums: ISZ[XElem] = for (c <- doc.elems("eClassifiers") if c.attrOr(xsiType, "") == "ecore:EEnum") yield c

/** "#//Name" (or "ecore:EClass #//Name") to Name. */
@pure def refName(s: String): String = {
  val k = ops.StringOps(s).lastIndexOf('/')
  return ops.StringOps(s).substring(k + 1, s.size)
}

@pure def supersOf(c: XElem): ISZ[String] = {
  c.attr("eSuperTypes") match {
    case Some(s) => return for (x <- ops.StringOps(s).split((ch: C) => ch == ' ')) yield refName(x)
    case _ => return ISZ()
  }
}

// classes, superclasses first
def orderClasses(): ISZ[XElem] = {
  var placed = HashSet.empty[String]
  var r = ISZ[XElem]()
  while (r.size < eClasses.size) {
    val before = r.size
    for (c <- eClasses) {
      val n = c.attr("name").get
      if (!placed.contains(n) && ops.ISZOps(supersOf(c)).forall((s: String) => placed.contains(s))) {
        placed = placed + n
        r = r :+ c
      }
    }
    if (r.size == before) {
      halt("cyclic superclasses")
    }
  }
  return r
}

val classes: ISZ[XElem] = orderClasses()
val classNames: ISZ[String] = for (c <- classes) yield c.attr("name").get
val enumNames: ISZ[String] = for (e <- eEnums) yield e.attr("name").get

@pure def indexOf(names: ISZ[String], n: String): Z = {
  val k = ops.ISZOps(names).indexOf(n)
  if (k >= names.size) {
    halt(s"unknown $n")
  }
  return k
}

@datatype class Feature(val owner: Z, val name: String, val kind: String, val many: B, val typ: Z,
                        val default: Option[String])

def stored(): ISZ[Feature] = {
  // the containments, to recognize the container references, which are their opposites
  var containments = HashSet.empty[String]
  for (c <- classes; f <- c.elems("eStructuralFeatures") if f.attrOr("containment", "false") == "true") {
    containments = containments + s"${c.attr("name").get}/${f.attr("name").get}"
  }
  var r = ISZ[Feature]()
  for (k <- classes.indices; f <- classes(k).elems("eStructuralFeatures")) {
    val name = f.attr("name").get
    val isRef = f.attrOr(xsiType, "") == "ecore:EReference"
    val opposite: String = f.attr("eOpposite") match {
      case Some(o) => ops.StringOps(o).substring(3, o.size) // "#//Class/feature"
      case _ => ""
    }
    if (f.attrOr("derived", "false") != "true" && f.attrOr("transient", "false") != "true" &&
      !(isRef && containments.contains(opposite))) {
      val t = refName(f.attr("eType").get)
      val (kind, typ): (String, Z) =
        if (isRef) (if (f.attrOr("containment", "false") == "true") "Containment" else "Ref", indexOf(classNames, t))
        else if (t == "EString") ("Str", -1)
        else if (t == "EBoolean") ("Bool", -1)
        else if (t == "EInt") ("Int", -1)
        else if (t == "EDouble") ("Real", -1)
        else ("Enum", indexOf(enumNames, t))
      r = r :+ Feature(k, name, kind, f.attrOr("upperBound", "1") == "-1", typ, f.attr("defaultValueLiteral"))
    }
  }
  return r
}

val features: ISZ[Feature] = stored()

@pure def featureIndex(owner: Z, name: String): Z = {
  for (k <- features.indices if features(k).owner == owner && features(k).name == name) {
    return k
  }
  return -1
}

/** The ecore's redefinitions of stored features ("redefines" annotations): (class, redefined, redefining), with
  * redefining -1 if it is derived. */
def redefinitionsOf(): ISZ[(Z, Z, Z)] = {
  var r = ISZ[(Z, Z, Z)]()
  for (k <- classes.indices; f <- classes(k).elems("eStructuralFeatures");
       a <- f.elems("eAnnotations") if a.attrOr("source", "") == "redefines";
       ref <- ops.StringOps(a.attr("references").get).split((ch: C) => ch == ' ')) {
    // "#//Class/feature"
    val parts = ops.StringOps(ops.StringOps(ref).substring(3, ref.size)).split((ch: C) => ch == '/')
    val redefined = featureIndex(indexOf(classNames, parts(0)), parts(1))
    if (redefined >= 0) {
      r = r :+ ((k, redefined, featureIndex(k, f.attr("name").get)))
    }
  }
  return r
}

val redefinitions: ISZ[(Z, Z, Z)] = redefinitionsOf()

// each class's cases in the pilot's EMF switch (SysMLSwitch.doSwitch), in the order it tries them: the class,
// then its superclasses

val switchJava: String = pilotFile("org.omg.sysml.model/src/main/java/org/omg/sysml/lang/sysml/util/SysMLSwitch.java")

def switchOrders(): ISZ[ISZ[Z]] = {
  val r = MSZ.create(classes.size, ISZ[Z]())
  var cur: Z = -1
  var order = ISZ[Z]()
  for (line <- ops.StringOps(switchJava).split((ch: C) => ch == '\n')) {
    val l = ops.StringOps(line).trim
    if (ops.StringOps(l).startsWith("case SysMLPackage.")) {
      if (cur >= 0) {
        r(cur) = order
      }
      cur = -2
      order = ISZ()
    } else if (cur != -1) {
      val k = ops.StringOps(l).stringIndexOf("result = case")
      if (k >= 0) {
        val rest = ops.StringOps(l).substring(k + 13, l.size)
        val name = ops.StringOps(rest).substring(0, ops.StringOps(rest).indexOf('('))
        val c = indexOf(classNames, name)
        if (cur == -2) {
          cur = c
        }
        order = order :+ c
      }
    }
  }
  if (cur >= 0) {
    r(cur) = order
  }
  for (c <- classes.indices if r(c).isEmpty && classes(c).attrOr("interface", "false") != "true") {
    halt(s"no switch case for ${classNames(c)}")
  }
  return r.toIS
}

val switchOrder: ISZ[ISZ[Z]] = switchOrders()

// each class's EMF classifier id: its position among the ecore's classes (EMF numbers classes before enumerations)
val classifierIds: ISZ[Z] = for (n <- classNames) yield indexOf(for (c <- eClasses) yield c.attr("name").get, n)

// the adapters (org.omg.sysml.logic/.../adapter): ElementAdapterFactory's cases (each creates the adapter named after
// its class), and each adapter class's superclass, as metaclasses (-1 for ElementAdapter's)

val adapterDir: String = "org.omg.sysml.logic/src/main/java/org/omg/sysml/adapter/"

/** The identifier at the start of s (letters, digits, _). */
@pure def identifierAt(s: String): String = {
  val cs = conversions.String.toCis(s)
  var i: Z = 0
  while (i < cs.size && (('a' <= cs(i) && cs(i) <= 'z') || ('A' <= cs(i) && cs(i) <= 'Z') || ('0' <= cs(i) && cs(i) <= '9') ||
    cs(i) == '_')) {
    i = i + 1
  }
  return conversions.String.fromCis(ops.ISZOps(cs).slice(0, i))
}

def adapterCases(): ISZ[Z] = {
  var r = ISZ[Z]()
  for (line <- ops.StringOps(pilotFile(st"${adapterDir}ElementAdapterFactory.java".render)).split((c: C) => c == '\n')) {
    val l = ops.StringOps(line).trim
    val k = ops.StringOps(l).stringIndexOf("return new ")
    if (k >= 0) {
      val name = identifierAt(ops.StringOps(l).substring(k + 11, l.size))
      r = r :+ indexOf(classNames, ops.StringOps(name).substring(0, name.size - 7)) // without "Adapter"
    }
  }
  return r
}

val adapterCaseClasses: ISZ[Z] = adapterCases()

def adapterParentsOf(): ISZ[(Z, Z)] = {
  var done = HashSet.empty[Z]
  var todo = adapterCaseClasses
  var r = ISZ[(Z, Z)]()
  while (todo.nonEmpty) {
    val c = todo(0)
    todo = ops.ISZOps(todo).drop(1)
    if (!done.contains(c)) {
      done = done + c
      val name = classNames(c)
      var parent: Z = -1
      for (line <- ops.StringOps(pilotFile(st"$adapterDir${name}Adapter.java".render)).split((ch: C) => ch == '\n')) {
        // abstract adapters too (ImportAdapter, InstantiationExpressionAdapter, LoopActionUsageAdapter,
        // RelationshipAdapter)
        val l0 = ops.StringOps(line).trim
        val l: String = if (ops.StringOps(l0).startsWith("public abstract class ")) st"public class ${ops.StringOps(l0).substring(22, l0.size)}".render else l0
        val prefix = st"public class ${name}Adapter extends ".render
        if (ops.StringOps(l).startsWith(prefix)) {
          val sup = identifierAt(ops.StringOps(l).substring(prefix.size, l.size))
          if (sup != "AdapterImpl") { // ElementAdapter's
            parent = indexOf(classNames, ops.StringOps(sup).substring(0, sup.size - 7))
          }
        }
      }
      r = r :+ ((c, parent))
      if (parent >= 0) {
        todo = todo :+ parent
      }
    }
  }
  return r
}

val adapterParents: ISZ[(Z, Z)] = adapterParentsOf()

// ImplicitGeneralizationMap's entries: (class (of its implementation class), kind, library type's qualified name)
def implicitGeneralizationsOf(): ISZ[(Z, String, String)] = {
  var r = ISZ[(Z, String, String)]()
  val text = pilotFile("org.omg.sysml.logic/src/main/java/org/omg/sysml/util/ImplicitGeneralizationMap.java")
  for (line <- ops.StringOps(text).split((c: C) => c == '\n')) {
    val l = ops.StringOps(line).trim
    if (ops.StringOps(l).startsWith("put(") && ops.StringOps(l).stringIndexOf("Impl.class") >= 0) {
      val impl = identifierAt(ops.StringOps(l).substring(4, l.size))
      val parts = ops.StringOps(l).split((c: C) => c == '"')
      // put(XImpl.class, "kind", "qualified name");
      r = r :+ ((indexOf(classNames, ops.StringOps(impl).substring(0, impl.size - 4)), parts(1), parts(3)))
    }
  }
  return r
}

val implicitGeneralizations: ISZ[(Z, String, String)] = implicitGeneralizationsOf()

// ---------------------------------------------------------------- output

// names that are reserved in Slang or Scala
val reserved: ISZ[String] = ISZ("Contract", "Deduce", "Invariant", "In", "At", "Old", "Idx", "Res", "All", "Exists",
  "T", "F", "assert", "assume", "print", "println", "eprint", "eprintln", "halt", "native", "apply", "unapply",
  "unapplySeq", "type", "val", "var", "def", "class", "object", "trait", "import", "package", "match", "case", "if",
  "else", "while", "for", "do", "yield", "return", "new", "this", "super", "with", "extends", "override", "lazy",
  "implicit", "private", "protected", "sealed", "final", "abstract", "throw", "try", "catch", "finally", "null",
  "true", "false", "macro", "forSome", "then", "enum", "given", "export")

/** A Slang identifier for a class (its id in Cls, its accessor object). */
@pure def className(n: String): String = {
  return if (ops.ISZOps(reserved).contains(n)) s"${n}Class" else n
}

/** A Slang identifier for a feature's accessor. */
@pure def accessorName(n: String): String = {
  return if (n == "type") "typ" else if (ops.ISZOps(reserved).contains(n)) s"${n}Feature" else n
}

@pure def upper(n: String): String = {
  return ops.StringOps(n).toUpper
}

@pure def quote(s: String): ST = {
  return st"\"${ops.StringOps(s).escapeST}\""
}

val header: ST =
  st"""// #Sireum
      |// Generated by hamr-sysml's bin/regen-pilot.cmd from org.omg.sysml/model/SysML.ecore of the SysML v2
      |// Pilot Implementation, release $release (https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation),
      |// and its EMF switch (org.omg.sysml.model/.../util/SysMLSwitch.java), which are under the Eclipse Public
      |// License 2.0. Changed: the metamodel's classes, stored features, enumerations and redefinitions, and the
      |// switch's order of cases, translated to Slang. This file is under the Eclipse Public License 2.0 (see license.md in
      |// this module). SPDX-License-Identifier: EPL-2.0
      |// Do not edit: run bin/regen-pilot.cmd."""

val classInfos: ISZ[ST] = for (c <- classes) yield
  st"ClassInfo(${quote(c.attr("name").get)}, ${if (c.attrOr("abstract", "false") == "true" || c.attrOr("interface", "false") == "true") "T" else "F"}, ISZ(${(for (s <- supersOf(c)) yield indexOf(classNames, s).string, ", ")}))"
val featureInfos: ISZ[ST] = for (f <- features) yield
  st"FeatureInfo(name = ${quote(f.name)}, owner = ${f.owner}, kind = FeatureKind.${f.kind}, many = ${if (f.many) "T" else "F"}, typ = ${f.typ}, default = ${f.default match { case Some(d) => st"Some(${quote(d)})"; case _ => st"None()" }})"
val enumInfos: ISZ[ST] = for (e <- eEnums) yield
  st"EnumInfo(${quote(e.attr("name").get)}, ISZ(${(for (l <- e.elems("eLiterals")) yield quote(l.attr("name").get), ", ")}))"

val metamodel: ST =
  st"""$header
      |package org.sireum.hamr.sysml.pilot.metamodel
      |
      |import org.sireum._
      |import org.sireum.hamr.sysml.kerml.model._
      |
      |/** The SysML v2 metamodel's classes, stored features and enumerations (release $release). */
      |object Metamodel {
      |
      |  val release: String = "$release"
      |
      |  val table: ClassTable = ClassTable.create(
      |    classes = ISZ(
      |      ${(classInfos, ",\n")}
      |    ),
      |    features = ISZ(
      |      ${(featureInfos, ",\n")}
      |    ),
      |    enums = ISZ(
      |      ${(enumInfos, ",\n")}
      |    ),
      |    redefinitions = ISZ(
      |      ${(for (r <- redefinitions) yield st"Redefinition(${r._1}, ${r._2}, ${r._3})", ",\n")}
      |    ))
      |
      |  /** Each class's cases in the pilot's EMF switch (SysMLSwitch.doSwitch, which picks a class's adapter or
      |    * post-processor), in the order it tries them: the class itself, then superclasses. */
      |  val switchOrder: ISZ[ISZ[Z]] = ISZ(
      |    ${(for (o <- switchOrder) yield st"ISZ(${(for (c <- o) yield c.string, ", ")})", ",\n")}
      |  )
      |
      |  /** Each class's EMF classifier id (SysMLPackage), which orders implied general types by kind. */
      |  val classifierId: ISZ[Z] = ISZ(${(for (i <- classifierIds) yield i.string, ", ")})
      |
      |  /** ElementAdapterFactory's cases: the classes whose adapter is created for them (named after the class). */
      |  val adapterCases: ISZ[Z] = ISZ(${(for (c <- adapterCaseClasses) yield c.string, ", ")})
      |
      |  /** Each adapter class (by its metaclass), with its superclass's (-1 for ElementAdapter). */
      |  val adapterParents: ISZ[(Z, Z)] = ISZ(
      |    ${(for (p <- adapterParents) yield st"(${p._1}, ${p._2})", ",\n")}
      |  )
      |
      |  /** ImplicitGeneralizationMap: (class, kind, qualified name of the library type), looked up along the class's
      |    * first superclasses (its implementation class's Java superclasses). */
      |  val implicitGeneralizations: ISZ[(Z, String, String)] = ISZ(
      |    ${(for (g <- implicitGeneralizations) yield st"(${g._1}, ${quote(g._2)}, ${quote(g._3)})", ",\n")}
      |  )
      |}
      |
      |/** Class indices (a class whose name is reserved in Slang gets "Class" after it, as InvariantClass). */
      |object Cls {
      |  ${(for (k <- classNames.indices) yield st"val ${className(classNames(k))}: Z = $k", "\n")}
      |}
      |
      |/** Feature indices, as Owner_feature. */
      |object Feat {
      |  ${(for (k <- features.indices) yield st"val ${classNames(features(k).owner)}_${features(k).name}: Z = $k", "\n")}
      |}
      |
      |${(for (e <- eEnums) yield
          st"""/** The literals of ${e.attr("name").get}, as their indices. */
              |object ${e.attr("name").get} {
              |  ${(for (k <- e.elems("eLiterals").indices) yield st"val ${upper(e.elems("eLiterals")(k).attr("name").get)}: Z = $k", "\n")}
              |}""", "\n\n")}
      |"""

@pure def accessor(k: Z): ST = {
  val f = features(k)
  val id = st"Feat.${classNames(f.owner)}_${f.name}"
  val n = accessorName(f.name)
  val (t, get): (String, String) = f.kind match {
    case "Str" => if (f.many) ("ISZ[String]", "strs") else ("Option[String]", "str")
    case "Bool" => ("Option[B]", "bool")
    case "Int" => ("Option[Z]", "int")
    case "Real" => ("Option[F64]", "real")
    case "Enum" => ("Option[Z]", "enumLiteral")
    case "Ref" => if (f.many) ("ISZ[Ref]", "refsOf") else ("Option[Ref]", "ref")
    case _ => ("ISZ[Z]", "childrenOf")
  }
  if ((f.kind == "Bool" || f.kind == "Int" || f.kind == "Real" || f.kind == "Enum") && f.many) {
    halt(s"many-valued ${f.kind} feature ${f.name}")
  }
  if (ops.ISZOps(redefinitions).exists((r: (Z, Z, Z)) => r._2 == k)) {
    // a subclass may store it in another feature, or not at all
    return st"@pure def $n(file: ElementFile, e: Z): $t = { return file.$get(e, Metamodel.table.storedFeature(file.classOf(e), $id)) }"
  }
  return st"@pure def $n(file: ElementFile, e: Z): $t = { return file.$get(e, $id) }"
}

val owners: ISZ[Z] = for (k <- classes.indices if ops.ISZOps(features).exists((f: Feature) => f.owner == k)) yield k

val accessors: ST =
  st"""$header
      |package org.sireum.hamr.sysml.pilot.metamodel
      |
      |import org.sireum._
      |import org.sireum.hamr.sysml.kerml.model._
      |
      |// Typed accessors for each class's own stored features: Class.feature(file, e). A value or reference is
      |// what the source wrote, without defaults; a containment gives the children, in order. A feature that a
      |// subclass redefines is read where the element's class stores it (FeatureTyping's type for
      |// Specialization.general).
      |
      |${(for (c <- owners) yield
          st"""object ${className(classNames(c))} {
              |  ${(for (k <- features.indices if features(k).owner == c) yield accessor(k), "\n")}
              |}""", "\n\n")}
      |"""

// ---------------------------------------------------------------- the grammars

val grammarFiles: ISZ[(String, String)] = ISZ(
  ("kermlExpressions", "org.omg.kerml.expressions.xtext/src/org/omg/kerml/expressions/xtext/KerMLExpressions.xtext"),
  ("kerml", "org.omg.kerml.xtext/src/org/omg/kerml/xtext/KerML.xtext"),
  ("sysml", "org.omg.sysml.xtext/src/org/omg/sysml/xtext/SysML.xtext"))

@pure def hex4(c: C): String = {
  val digits = conversions.String.toCis("0123456789abcdef")
  var v = c.toZ
  if (v > 0xFFFF) {
    halt(s"character outside the Basic Multilingual Plane: $v")
  }
  var r = ISZ[C]()
  for (_ <- 0 until 4) {
    r = digits(v % 16) +: r
    v = v / 16
  }
  return conversions.String.fromCis(r)
}

/** A Scala string literal for s, with every character outside printable ASCII escaped. */
@pure def literal(s: String): ST = {
  var r = ISZ[String]()
  for (c <- conversions.String.toCis(s)) {
    if (c == '"') {
      r = r :+ "\\\""
    } else if (c == '\\') {
      r = r :+ "\\\\"
    } else if (c == '\n') {
      r = r :+ "\\n"
    } else if (c == '\r') {
      r = r :+ "\\r"
    } else if (c == '\t') {
      r = r :+ "\\t"
    } else if (' ' <= c && c <= '~') {
      r = r :+ conversions.String.fromCis(ISZ(c))
    } else {
      r = r :+ s"\\u${hex4(c)}"
    }
  }
  return st"\"${(r, "")}\""
}

/** s in pieces of at most n characters (a string constant is limited to 65535 bytes). */
@pure def pieces(s: String, n: Z): ISZ[String] = {
  val cs = conversions.String.toCis(s)
  var r = ISZ[String]()
  var i: Z = 0
  while (i < cs.size) {
    val e: Z = if (i + n < cs.size) i + n else cs.size
    r = r :+ conversions.String.fromCis(ops.ISZOps(cs).slice(i, e))
    i = e
  }
  return r
}

@pure def grammarDef(name: String, path: String, parts: ISZ[String]): ST = {
  val refs: ISZ[ST] = for (k <- parts.indices) yield st"conversions.String.toCis(${name}Part$k)"
  val vals: ISZ[ST] = for (k <- parts.indices) yield st"val ${name}Part$k: String = ${literal(parts(k))}"
  // joined as characters, not with st"...".render, which changes the line endings
  return st"""/** $path, as it is (with its line endings) */
             |def $name: String = {
             |  return conversions.String.fromCis(${(refs, " ++ ")})
             |}
             |
             |${(vals, "\n")}"""
}

val grammarDefs: ISZ[ST] = for (g <- grammarFiles) yield grammarDef(g._1, g._2, pieces(pilotFile(g._2), 8000))

val grammars: ST =
  st"""// #Sireum
      |// Generated by hamr-sysml's bin/regen-pilot.cmd: the Xtext grammars of the SysML v2 Pilot Implementation,
      |// release $release (https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation), as they are, each
      |// with its copyright and license notice (the Eclipse Public License 2.0). Changed: their text is put into
      |// Slang string constants. This file is under the Eclipse Public License 2.0 (see license.md in this module).
      |// SPDX-License-Identifier: EPL-2.0
      |// Do not edit: run bin/regen-pilot.cmd.
      |package org.sireum.hamr.sysml.pilot.metamodel
      |
      |import org.sireum._
      |
      |/** The pilot's Xtext grammars (release $release), from which the element builder makes its tables. */
      |object Grammars {
      |
      |  ${(grammarDefs, "\n\n")}
      |}
      |"""

outDir.mkdirAll()
(outDir / "Metamodel.scala").writeOver(metamodel.render)
(outDir / "Accessors.scala").writeOver(accessors.render)
(outDir / "Grammars.scala").writeOver(grammars.render)
println(s"Release $release: ${classes.size} classes, ${features.size} stored features, ${eEnums.size} enumerations, ${redefinitions.size} redefinitions, ${adapterCaseClasses.size} adapter cases, ${adapterParents.size} adapter classes, ${implicitGeneralizations.size} implicit generalizations, ${grammarFiles.size} grammars; wrote $outDir")
