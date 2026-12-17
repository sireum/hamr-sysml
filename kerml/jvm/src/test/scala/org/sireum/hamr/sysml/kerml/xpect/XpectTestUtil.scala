package org.sireum.hamr.sysml.kerml.xpect

import org.sireum._
import org.sireum.hamr.sysml.kerml.Pilot

object XpectTestUtil {

  /** Downloads the pilot release's Xpect tests and their library files into resourceDir/pilot, once per
    * release, and returns that directory. Only the two Xpect test projects are kept. */
  def fetchPilotTests(resourceDir: Os.Path): Os.Path = {
    val dest = resourceDir / "pilot"
    val versionFile = dest / ".version"
    if (!versionFile.exists || versionFile.read != Pilot.release) {
      dest.removeAll()
      val url = s"${Pilot.repository}/archive/refs/tags/${Pilot.release}.zip"
      println(s"Downloading $url ...")
      val zip = Os.tempFix("pilot", ".zip")
      zip.downloadFrom(url)
      val tmp = Os.tempDir()
      zip.unzipTo(tmp)
      zip.removeAll()
      val root = tmp.list(0)
      dest.mkdirAll()
      for (p <- ISZ[Predef.String]("org.omg.kerml.xpect.tests", "org.omg.sysml.xpect.tests")) {
        (root / p).moveTo(dest / p)
      }
      for (f <- root.list if ops.StringOps(f.name).startsWith("LICENSE")) {
        f.moveTo(dest / f.name)
      }
      tmp.removeAll()
      versionFile.writeOver(Pilot.release)
    }
    return dest
  }

  def jsonString(s: Predef.String): Predef.String = {
    val b = new scala.collection.mutable.StringBuilder("\"")
    for (c <- s) c match {
      case '"' => b.append("\\\"")
      case '\\' => b.append("\\\\")
      case '\n' => b.append("\\n")
      case '\r' => b.append("\\r")
      case '\t' => b.append("\\t")
      case c if c < ' ' => b.append(f"\\u${c.toInt}%04x")
      case c => b.append(c)
    }
    b.append('"').toString
  }

  /** What the reader found, for the pilot check: per file its path (relative to pilotDir), suite,
    * ResourceSet and statements. */
  def toJson(pilotDir: Os.Path, tests: Seq[(Os.Path, Xpect.Test)]): String = {
    val files = for ((f, t) <- tests) yield {
      val rs = t.resourceSet.elements.map(_.path match {
        case Some(p) => jsonString(p.value)
        case _ => "null"
      }).mkString("[", ",", "]")
      val stmts = for (s <- t.statements.elements) yield {
        val items = s.items.elements.map(i => s"""{"text":${jsonString(i.text.value)},"negated":${i.negated},"wildcard":${i.wildcard}}""").mkString("[", ",", "]")
        val at = s.at match {
          case Some(v) => jsonString(v.value)
          case _ => "null"
        }
        s"""{"method":${jsonString(s.method.value)},"ignore":${s.ignore},"at":$at,"target":${s.target},""" +
          s""""nextLine":[${s.nextLine.offset},${s.nextLine.length}],"items":$items}"""
      }
      s"""{"file":${jsonString(pilotDir.relativize(f).toString)},"suite":${jsonString(t.suite.value)},"resourceSet":$rs,""" +
        s""""statements":${stmts.mkString("[", ",\n", "]")}}"""
    }
    String(files.mkString("[\n", ",\n", "\n]\n"))
  }

  def unescape(s: Predef.String): Predef.String = {
    val b = new scala.collection.mutable.StringBuilder
    var i = 0
    while (i < s.length) {
      val c = s.charAt(i)
      if (c == '\\' && i + 1 < s.length) {
        s.charAt(i + 1) match {
          case 't' => b.append('\t')
          case 'n' => b.append('\n')
          case 'r' => b.append('\r')
          case o => b.append(o)
        }
        i += 2
      } else {
        b.append(c)
        i += 1
      }
    }
    b.toString
  }

  def values(field: Predef.String): ISZ[String] =
    if (field.isEmpty) ISZ() else ISZ(field.split('\u001f').toIndexedSeq.map(v => String(unescape(v))): _*)

  /** Compares the pilot's results (one record per line, fields separated by tabs, written by the
    * pilot check) with the expectations:
    *  - I file severity offset length issue: an issue the pilot reports in the file;
    *  - S file index SCOPE all inScope: a scope statement's names, and the listed names that resolve;
    *  - S file index NAME name: the qualified name a linkedName statement's reference resolves to;
    *  - S file index VALUES values: the values of an exportedObjects statement;
    *  - S file index FAIL message: the statement could not be evaluated.
    * Returns the mismatches. */
  def compare(tests: Seq[(Os.Path, Xpect.Test)], actual: Os.Path, rel: Os.Path => Predef.String): Seq[Predef.String] = {
    val issues = scala.collection.mutable.Map[Predef.String, Vector[(Xpect.Severity.Type, Z, Z, String)]]()
    val results = scala.collection.mutable.Map[(Predef.String, Int), Array[Predef.String]]()
    for (line <- actual.read.value.split('\n') if line.nonEmpty) {
      val f = line.split("\t", -1)
      f(0) match {
        case "I" =>
          val sev = f(2) match {
            case "ERROR" => Xpect.Severity.Error
            case "WARNING" => Xpect.Severity.Warning
            case _ => Xpect.Severity.Info
          }
          issues(f(1)) = issues.getOrElse(f(1), Vector()) :+ ((sev, Z(f(3).toInt), Z(f(4).toInt), String(unescape(f(5)))))
        case "S" => results((f(1), f(2).toInt)) = f.drop(3)
        case _ =>
      }
    }
    var failures = Vector[Predef.String]()
    for ((file, t) <- tests) {
      val name = rel(file)
      val fileIssues = issues.getOrElse(name, Vector())
      for ((s, idx) <- t.statements.elements.zipWithIndex if !s.ignore) {
        val where = s"$name:${s.region.offset} XPECT ${s.method}"
        def fail(m: Predef.String): Unit = failures = failures :+ s"$where: $m"
        if (s.consumes.nonEmpty) {
          val onLine = for ((sev, o, l, text) <- fileIssues if ops.ISZOps(s.consumes).contains(sev) && s.nextLine.overlaps(o, l)) yield text
          if (s.shape == Xpect.Shape.NoExpectation) {
            if (onLine.nonEmpty) fail(s"expected none, found ${onLine.mkString("; ")}")
          } else if (onLine.isEmpty) {
            fail("no issues found in the next line")
          } else if (!Xpect.matches(s.items, ISZ(onLine: _*))) {
            fail(s"expected ${s.items.elements.map(_.text).mkString("; ")}, found ${onLine.mkString("; ")}")
          }
        } else results.get((name, idx)) match {
          case scala.Some(Array("SCOPE", all, inScope)) =>
            val ins = values(inScope).elements.toSet
            val act = Xpect.scopeActual(s.items, values(all), (n: String) => B(ins.contains(n)))
            if (!Xpect.matches(s.items, act))
              fail(s"expected ${s.items.elements.map(i => (if (i.negated) "!" else "") + i.text).mkString(", ")}; scope ${act.elements.mkString(", ")}")
          case scala.Some(Array("NAME", n)) =>
            val exp = s.expectation.getOrElse(String(""))
            if (!Xpect.matchesText(exp, String(unescape(n)))) fail(s"expected $exp, found ${unescape(n)}")
          case scala.Some(Array("VALUES", vs)) =>
            if (!Xpect.matches(s.items, values(vs))) fail(s"expected ${s.items.elements.map(_.text).mkString("; ")}, found ${values(vs).elements.mkString("; ")}")
          case scala.Some(Array("FAIL", m)) => fail(unescape(m))
          case scala.Some(other) => fail(s"unexpected result ${other.mkString(" ")}")
          case scala.None => fail("no result from the pilot")
        }
      }
      for ((sev, o, l, text) <- fileIssues if !t.consumes(sev, o, l)) {
        failures = failures :+ s"$name: unexpected $sev at $o: $text"
      }
    }
    failures
  }
}
