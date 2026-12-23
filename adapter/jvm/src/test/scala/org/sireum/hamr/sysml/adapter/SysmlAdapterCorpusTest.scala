package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.{SourceText, Span}
import org.sireum.message.Reporter
import org.sireum.test.TestSuite

/** The SysML adapter over the corpus (`RobustParsers-requirements.md` §7.11 and §10 criteria 2, 4, and 9 for it;
  * `RobustParsers-phase5-plan.md` step 8). Corpora: every `.sysml` file of hamr/codegen's test resources (INSPECTA-models
  * included), which hamr/sysml must accept and the adapter index with no anomaly and no GUMBO error; and, reported only,
  * those of hamr/sysml's front-end test resources (the OMG examples and the standard library among them, much of it
  * beyond the subset hamr/sysml reads). Criterion 2 on the AST: files accepted, declarations indexed, GUMBO annexes
  * re-scanned, AST nodes without positions. Criterion 4 (`SysmlGumboCrossCheck`): each annex's host and kind, and its
  * re-scan holding exactly the GUMBO clauses the front end's AST holds (kind, id, owner), each spanning what the AST's
  * normalized position spans, with the same descriptor, predicates, infoflow endpoints, `modifies` lists, and schema
  * elements. Criterion 9: the adapter's time (lexing, normalization, index, re-scan),
  * measured apart from the front end's, and its growth on generated files. */
class SysmlAdapterCorpusTest extends TestSuite {

  type SMap[K, V] = scala.collection.immutable.Map[K, V]

  /** the hamr/sysml checkout (this file is `adapter/jvm/src/test/scala/org/sireum/hamr/sysml/adapter/…`) */
  val sysmlHome: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up

  val codegenResources: Os.Path = sysmlHome.up / "codegen" / "jvm" / "src" / "test" / "resources"

  val frontendResources: Os.Path = sysmlHome / "frontend" / "jvm" / "src" / "test" / "resources"

  /** the `.sysml` files under `root` (symbolic links followed, each directory once), sorted */
  def walk(root: Os.Path): Vector[Os.Path] = {
    val skip = scala.collection.immutable.Set(".git", "target", "out")
    val seen = scala.collection.mutable.HashSet[Predef.String]()
    val r = scala.collection.mutable.ArrayBuffer[Os.Path]()
    def rec(d: java.io.File): Unit = if (seen.add(d.getCanonicalPath)) {
      val es = d.listFiles()
      if (es != null) for (e <- es.sortBy(_.getName)) {
        if (e.isDirectory) {
          if (!skip.contains(e.getName)) rec(e)
        } else if (e.getName.endsWith(".sysml")) r += Os.path(e.getPath)
      }
    }
    if (root.exists) rec(new java.io.File(root.value.value))
    r.toVector
  }

  // ---------------------------------------------------------------------------------------------------- the run

  case class FileResult(path: Os.Path, accepted: Boolean, firstError: Predef.String, index: scala.Option[SysmlIndex],
                        frontNanos: Long, adapterNanos: Long, diffs: Vector[(Predef.String, Predef.String)],
                        counts: SMap[Predef.String, Int])

  def run(f: Os.Path): FileResult = {
    val text = f.read
    val uri = Some(f.toUri)
    val t0 = System.nanoTime
    val (topOpt, msgs) = SysmlFrontEnd_Ext.parse(uri, text)
    val t1 = System.nanoTime
    topOpt match {
      case Some(top) =>
        val reporter = Reporter.create
        val t2 = System.nanoTime
        val ix = SysmlIndex.build(SourceText.create(uri, text), top, reporter)
        val t3 = System.nanoTime
        val diffs = scala.collection.mutable.ArrayBuffer[(Predef.String, Predef.String)]()
        val counts = scala.collection.mutable.HashMap[Predef.String, Int]()
        SysmlGumboCrossCheck.check(ix, top, (c, d) => diffs += ((c, d)), (c, n) => counts(c) = counts.getOrElse(c, 0) + n)
        for (m <- reporter.messages) diffs += (("GUMBO re-scan message", m.toString))
        FileResult(f, accepted = true, "", scala.Some(ix), t1 - t0, t3 - t2, diffs.toVector, counts.toMap)
      case _ =>
        val e = msgs.elements.find(_.isError).map(_.toString).getOrElse("(no error message)")
        FileResult(f, accepted = false, e, scala.None, t1 - t0, 0L, Vector(), scala.collection.immutable.Map())
    }
  }

  def report(name: Predef.String, root: Os.Path, rs: Vector[FileResult]): Unit = {
    val acc = rs.filter(_.accepted)
    val ixs = acc.flatMap(_.index)
    println(s"[sysmlcorpus] $name: ${rs.size} files under $root; accepted ${acc.size}; rejected ${rs.size - acc.size}")
    for (r <- rs if !r.accepted) println(s"[sysmlcorpus]   rejected ${root.relativize(r.path)}: ${r.firstError.take(200)}")
    val kinds = ixs.flatMap(_.symbols.elements).groupBy(_.kind.name.value).map(p => s"${p._1} ${p._2.size}").toVector.sorted
    println(s"[sysmlcorpus]   declarations indexed ${ixs.map(_.symbols.size.toInt).sum}: ${kinds.mkString(", ")}")
    println(s"[sysmlcorpus]   AST nodes met ${ixs.map(_.nodes.toInt).sum}, without position ${ixs.map(_.nodesWithoutPosition.toInt).sum}, not indexed (comments, imports, aliases, …) ${ixs.map(_.others.toInt).sum}")
    val annexes = ixs.flatMap(_.gumbo.elements.map(_._2))
    val ck = annexes.flatMap(_.clauses.elements).groupBy(_.kind.name.value).map(p => s"${p._1} ${p._2.size}").toVector.sorted
    println(s"[sysmlcorpus]   GUMBO annexes re-scanned ${annexes.size} (libraries ${annexes.count(_.isLibrary)}), files with GUMBO ${ixs.count(_.gumbo.nonEmpty)}; clauses ${annexes.map(_.clauses.size.toInt).sum}: ${ck.mkString(", ")}")
    println(s"[sysmlcorpus]   anomalies ${ixs.map(_.anomalies.size.toInt).sum}, adapter lexical errors ${ixs.map(_.lexErrors.toInt).sum}, GUMBO errors ${ixs.map(_.gumboErrors.toInt).sum}, tokens ${ixs.map(_.tokens.size.toInt).sum}")
    val counts = acc.flatMap(_.counts.toSeq).groupBy(_._1).map(p => s"${p._1} ${p._2.map(_._2).sum}").toVector.sorted
    println(s"[sysmlcorpus]   cross-check: ${counts.mkString(", ")}")
    val diffs = acc.flatMap(r => r.diffs.map(d => (d._1, s"${root.relativize(r.path)}: ${d._2}"))).groupBy(_._1)
    for ((c, ds) <- diffs.toVector.sortBy(_._1)) {
      println(s"[sysmlcorpus]   DIFF $c: ${ds.size}")
      for (d <- ds.take(5)) println(s"[sysmlcorpus]     ${d._2}")
    }
    for (r <- acc; ix <- r.index; (o, why) <- ix.anomalies.elements.take(3))
      println(s"[sysmlcorpus]   anomaly ${root.relativize(r.path)} ${ix.source.pos(Span(o, 1))}: $why")
    val front = rs.map(_.frontNanos).sum / 1e6
    val adapter = acc.map(_.adapterNanos).sum / 1e6
    println(f"[sysmlcorpus]   time (first pass, cold): front end $front%.0f ms, adapter $adapter%.0f ms")
  }

  /** the corpus files hamr/sysml's front end rejects, with the reason (improving its acceptance is a separate task,
    * §7.11); each must still be rejected, so that the list stays true */
  val excluded: SMap[Predef.String, Predef.String] = scala.collection.immutable.Map(
    "models/INSPECTA-models/AGREE-SysMLv2/agree-in-language-comment/Integer_Toy.sysml" ->
      "an AGREE example (AGREE in language comments), read by no HAMR test; hamr/sysml's parser rejects it at line 2 ('extraneous input import')")

  "codegen test resources: accepted, indexed, and GUMBO equal to the AST" in {
    val files = walk(codegenResources)
    assert(files.size >= 100)
    val rs = files.map(run)
    report("codegen test resources", codegenResources, rs)
    for ((rel, why) <- excluded) println(s"[sysmlcorpus]   excluded $rel: $why")
    for (r <- rs) {
      val rel = codegenResources.relativize(r.path).value.value
      if (excluded.contains(rel)) assert(!r.accepted, s"$rel is accepted now: remove it from the exclusions")
      else assert(r.accepted, s"hamr/sysml rejects $rel: ${r.firstError}")
    }
    val ixs = rs.flatMap(_.index)
    assert(ixs.forall(_.anomalies.isEmpty), "a position did not normalize")
    assert(ixs.forall(_.errorCount == 0), "a lexical or GUMBO error")
    assert(rs.forall(_.diffs.isEmpty), "the re-scan differs from the AST")
    assert(ixs.map(_.gumbo.size.toInt).sum >= 90 && ixs.map(_.symbols.size.toInt).sum >= 5000)
  }

  "hamr/sysml front-end test resources (reported)" in {
    // (without the codegen resources some of its models link to)
    val codegenCanon = new java.io.File(codegenResources.value.value).getCanonicalPath + java.io.File.separator
    val files = walk(frontendResources).filter(f => !new java.io.File(f.value.value).getCanonicalPath.startsWith(codegenCanon))
    val rs = files.map(run)
    report("hamr/sysml front-end test resources", frontendResources, rs)
    val ixs = rs.flatMap(_.index)
    assert(ixs.forall(_.errorCount == 0), "a lexical or GUMBO error in a file the front end accepts")
  }

  // ------------------------------------------------------------------------------------------- criterion 9

  /** a generated package of `parts` part definitions, each with ports, an attribute, and a GUMBO subclause (16 lines) */
  def synthetic(parts: Int): Predef.String = {
    val sb = new java.lang.StringBuilder
    sb.append("package Gen {\n")
    for (i <- 0 until parts) sb.append(
      s"""    part def T$i {
         |        port a$i: DataPort { in :>> type : Base_Types::Integer_32; }
         |        port b$i: DataPort { out :>> type : Base_Types::Integer_32; }
         |        attribute x$i : Base_Types::Integer_32;
         |        language "GUMBO" /*{
         |            state
         |                s$i: Base_Types::Integer_32;
         |            integration
         |                assume ia$i "an assumption": a$i >= 0 [i32];
         |                guarantee ig$i: b$i >= 0 [i32];
         |            compute
         |                modifies s$i;
         |                guarantee cg$i "a guarantee
         |                  |on two lines": b$i == a$i + 1 [i32] implies (0 .. 3) -> forAll {i; i >= 0 [i32]};
         |        }*/
         |    }
         |""".stripMargin)
    sb.append("}\n")
    sb.toString
  }

  /** (median, min, max) in ms of `runs` timed runs of `f` after `warm` untimed ones */
  def timed(warm: Int, runs: Int)(f: => Unit): (Double, Double, Double) = {
    for (_ <- 0 until warm) f
    val ts = (0 until runs).map { _ => val t0 = System.nanoTime; f; (System.nanoTime - t0) / 1e6 }.sorted
    (ts(ts.size / 2), ts.head, ts.last)
  }

  "speed: the adapter apart from the front end, growth, lookups" in {
    val files = walk(codegenResources).filter(f => !excluded.contains(codegenResources.relativize(f).value.value))
    val inputs = files.map { f =>
      val text = f.read
      val (topOpt, _) = SysmlFrontEnd_Ext.parse(Some(f.toUri), text)
      (SourceText.create(Some(f.toUri), text), text, topOpt.get)
    }
    val lines = inputs.map(_._1.lineStarts.size.toInt).sum
    val (fm, fmin, fmax) = timed(2, 5) { for ((src, text, _) <- inputs) SysmlFrontEnd_Ext.parse(src.uriOpt, text) }
    val (am, amin, amax) = timed(3, 5) { for ((src, _, top) <- inputs) SysmlIndex.build(src, top, Reporter.create) }
    println(f"[sysmlcorpus] speed: codegen corpus, ${inputs.size} files, $lines lines: front end median $fm%.1f ms (min $fmin%.1f, max $fmax%.1f); adapter (lexing, normalization, index, GUMBO re-scan) median $am%.1f ms (min $amin%.1f, max $amax%.1f)")
    val largest = inputs.maxBy(_._2.size)
    val (lm, lmin, lmax) = timed(5, 7) { SysmlIndex.build(largest._1, largest._3, Reporter.create) }
    println(f"[sysmlcorpus] speed: largest file ${largest._1.uriOpt.get.value.split('/').last} (${largest._1.lineStarts.size} lines): adapter median $lm%.2f ms (min $lmin%.2f, max $lmax%.2f)")
    // growth: the adapter's time per line on generated files of 2,500 to 20,000 lines
    val sizes = Seq(156, 312, 625, 1250)
    val perLine = for (n <- sizes) yield {
      val text = synthetic(n)
      val src = SourceText.create(Some(String(s"gen$n.sysml")), text)
      val (topOpt, msgs) = SysmlFrontEnd_Ext.parse(src.uriOpt, String(text))
      assert(topOpt.nonEmpty, msgs.elements.mkString("\n"))
      val t0 = System.nanoTime
      SysmlFrontEnd_Ext.parse(src.uriOpt, String(text))
      val front = (System.nanoTime - t0) / 1e6
      val (m, mn, mx) = timed(2, 5) { SysmlIndex.build(src, topOpt.get, Reporter.create) }
      val ix = SysmlIndex.build(src, topOpt.get, Reporter.create)
      assert(ix.errorCount == 0 && ix.anomalies.isEmpty && ix.gumbo.size == n)
      val nl = src.lineStarts.size.toInt
      println(f"[sysmlcorpus] speed: generated $nl lines ($n parts): front end $front%.0f ms; adapter median $m%.1f ms (min $mn%.1f, max $mx%.1f), ${m * 1000 / nl}%.2f us/line")
      if (nl >= 10000 && nl < 20000) assert(m < 1000.0, "the adapter takes a second or more on a 10,000-line file")
      (m / nl, ix)
    }
    val growth = perLine.last._1 / perLine.head._1
    println(f"[sysmlcorpus] speed: time per line, largest over smallest: $growth%.2f")
    assert(growth < 3.0, "the adapter's time grows faster than linearly")
    // lookups on the largest generated index
    val ix = perLine.last._2
    val n = sizes.last
    var found = 0
    val (qm, _, _) = timed(1, 3) {
      found = 0
      for (i <- 0 until n) {
        val d = ix.definition(String(s"Gen::T$i"))
        if (d.size == 1 && ix.gumboClause(d(0).id, String(s"cg$i")).size == 1) found += 1
      }
    }
    assert(found == n)
    println(f"[sysmlcorpus] speed: lookups (a qualified definition, then a GUMBO clause in it) on the ${n}-part index: ${qm * 1e6 / n}%.0f ns per pair")
  }
}
