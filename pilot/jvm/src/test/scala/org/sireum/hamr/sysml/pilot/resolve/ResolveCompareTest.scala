// SPDX-License-Identifier: EPL-2.0 (this module's license; see license.md)
package org.sireum.hamr.sysml.pilot.resolve

import org.sireum._
import org.sireum.hamr.sysml.kerml.model._
import org.sireum.hamr.sysml.kerml.xpect.XpectTestUtil
import org.sireum.hamr.sysml.pilot.Loader
import org.sireum.hamr.sysml.pilot.metamodel.Metamodel
import org.sireum.test._
import scala.jdk.CollectionConverters._

/** Compares what each reference resolves to with what the pilot resolves it to, as PilotResolve (in the archive's
  * layout folder) lists it: each set of files loaded in the pilot's order (its O lines), its listed files resolved
  * in order (its F lines), and each reference of their elements compared (by element, feature and index), as are
  * each element's implied general types (its G lines) and the rest compare describes. Runs only when
  * KERML_PILOT_DUMPS names a folder with the listings. Until phase 2 is done it reports how many match, by kind of
  * reference and by class, and fails if fewer match than the floors given for the set. */
trait ResolveComparison { this: TestSuite =>

  val t: ClassTable = Metamodel.table

  lazy val pilotDir: Os.Path = XpectTestUtil.fetchPilotTests(Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up /
    "kerml" / "jvm" / "src" / "test" / "resources")

  lazy val hamrDir: Os.Path = Os.path(implicitly[sourcecode.File].value).up.up.up.up.up.up.up.up.up.up.up.up.up

  lazy val aadlDir: Os.Path = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models" /
    "sysmlv2-models" / "sysml-aadl-libraries"

  lazy val index: Option[LibraryIndex] = LibraryIndex.fromJson((pilotDir / "sysml.library" / ".index.json").read)

  /** One element's references in the pilot: (feature, index) to target. */
  type Refs = Predef.Map[(Predef.String, Int), Predef.String]

  /** One element's implied general types in the pilot: (specialization kind, target), in no order. */
  type Gens = Vector[(Predef.String, Predef.String)]

  /** An element created since loading (in a file: "file#N<k>"; detached: "H(owner)slot[k]/path"): its class, its
    * container's id and its index there, its references, its implied general types, its implicit featuring types
    * and its implicit binding connectors ("member:id" then "feature:id"). */
  case class PCreated(cls: Predef.String, container: Predef.String, index: Int, refs: Refs, gens: Gens,
                      featuring: Vector[Predef.String], bindings: Vector[Predef.String])

  case class PSet(label: Predef.String, order: Vector[Predef.String], files: Vector[(Predef.String, Predef.Map[Int, Refs])],
                  gens: Predef.Map[Predef.String, Predef.Map[Int, Gens]], created: Predef.Map[Predef.String, PCreated],
                  featuring: Predef.Map[Predef.String, Predef.Map[Int, Vector[Predef.String]]],
                  bindings: Predef.Map[Predef.String, Predef.Map[Int, Vector[Predef.String]]])

  def readSets(path: Os.Path): Vector[PSet] = {
    var sets = Vector[PSet]()
    var label: Predef.String = null
    var order = Vector[Predef.String]()
    var files = Vector[(Predef.String, Predef.Map[Int, Refs])]()
    var file: Predef.String = null
    var elems = Predef.Map[Int, Refs]()
    var gens = Predef.Map[Predef.String, Predef.Map[Int, Gens]]()
    var fileGens = Predef.Map[Int, Gens]()
    var created = Predef.Map[Predef.String, PCreated]()
    var featuring = Predef.Map[Predef.String, Predef.Map[Int, Vector[Predef.String]]]()
    var fileFeaturing = Predef.Map[Int, Vector[Predef.String]]()
    var bindings = Predef.Map[Predef.String, Predef.Map[Int, Vector[Predef.String]]]()
    var fileBindings = Predef.Map[Int, Vector[Predef.String]]()
    var elem = -1
    var createdId: Predef.String = null // the created element being read
    var inDetached = false
    def endFile(): Unit = {
      if (file != null) {
        files :+= (file, elems); gens += file -> fileGens; featuring += file -> fileFeaturing
        bindings += file -> fileBindings
      }
      file = null; elems = Predef.Map(); fileGens = Predef.Map(); fileFeaturing = Predef.Map()
      fileBindings = Predef.Map(); elem = -1; createdId = null
    }
    def endSet(): Unit = {
      endFile()
      if (label != null) sets :+= PSet(label = label, order = order, files = files, gens = gens, created = created,
        featuring = featuring, bindings = bindings)
      order = Vector(); files = Vector(); gens = Predef.Map(); created = Predef.Map(); featuring = Predef.Map()
      bindings = Predef.Map()
      inDetached = false
    }
    def updateCreated(f: PCreated => PCreated): Unit = if (createdId != null) created += createdId -> f(created(createdId))
    for (line <- scala.io.Source.fromFile(path.value.value, "UTF-8").getLines()) {
      val p = line.split("\t", -1)
      p(0) match {
        case "S" => endSet(); label = p(1)
        case "O" => order :+= p(1)
        case "F" => endFile(); file = p(1); inDetached = false
        case "D" => endFile(); inDetached = true
        case "E" =>
          elem = if (file != null && p(1).forall(_.isDigit)) p(1).toInt else -1
          createdId = if (elem >= 0) null else if (inDetached) p(1) else if (file != null) s"$file#${p(1)}" else null
          if (createdId != null)
            created += createdId -> PCreated(cls = p(2), container = p(3), index = scala.util.Try(p(5).toInt).getOrElse(0),
              refs = Predef.Map(), gens = Vector(), featuring = Vector(), bindings = Vector())
        case "R" if elem >= 0 =>
          elems += elem -> (elems.getOrElse(elem, Predef.Map()) + ((p(1), p(2).toInt) -> p(3)))
        case "R" => updateCreated(c => c.copy(refs = c.refs + ((p(1), p(2).toInt) -> p(3))))
        case "G" if elem >= 0 => fileGens += elem -> (fileGens.getOrElse(elem, Vector()) :+ (p(1), p(2)))
        case "G" => updateCreated(c => c.copy(gens = c.gens :+ (p(1), p(2))))
        case "T" if elem >= 0 => fileFeaturing += elem -> (fileFeaturing.getOrElse(elem, Vector()) :+ p(1))
        case "T" => updateCreated(c => c.copy(featuring = c.featuring :+ p(1)))
        case "B" if elem >= 0 => fileBindings += elem -> (fileBindings.getOrElse(elem, Vector()) :+ s"${p(1)}:${p(3)}")
        case "B" => updateCreated(c => c.copy(bindings = c.bindings :+ s"${p(1)}:${p(3)}"))
        case _ =>
      }
    }
    endSet()
    sets
  }

  val cache: FileCache = FileCache.empty

  /** The library's files as prepared last (PreparedLibrary: their tables and exported names, shared by the
    * resolutions of the sets that begin with them), and how many times they were prepared. */
  var libFiles: Vector[ElementFile] = Vector()
  var libPrepared: scala.Option[PreparedLibrary] = scala.None
  var preparations: Int = 0

  /** A resolver for a set's files (labels, in order), its leading library files ("stdlib:") prepared once: again
    * only when they are not the very file objects prepared last (the file cache gives the same object for the same
    * content and URI). */
  def resolverOf(labels: scala.IndexedSeq[Predef.String], files: scala.IndexedSeq[ElementFile],
                 isSysML: scala.IndexedSeq[B], index: Option[LibraryIndex], indexLoaded: B): Resolver = {
    val n = labels.segmentLength(_.startsWith("stdlib:"))
    val lib = files.take(n)
    if (libPrepared.isEmpty || lib.size != libFiles.size || lib.indices.exists(i => !(lib(i) eq libFiles(i)))) {
      libPrepared = scala.Some(PreparedLibrary.create(ISZ(lib: _*), ISZ(isSysML.take(n): _*)))
      libFiles = lib.toVector
      preparations += 1
    }
    val l = libPrepared.get
    Resolver.createWith(md = Model.createAfter(l.tables, ISZ(files.drop(n): _*), ISZ(isSysML.drop(n): _*)),
      lib = Some(l), index = index, indexLoaded = indexLoaded)
  }

  /** The file a listing's label names: in the standard library ("stdlib:"), in the AADL library aadl ("aadl:"),
    * else in root. */
  def pathOf(root: Os.Path, aadl: Os.Path, label: Predef.String): Os.Path =
    if (label.startsWith("stdlib:")) pilotDir / "sysml.library" / label.substring(7)
    else if (label.startsWith("aadl:")) aadl / label.substring(5)
    else root / label

  /** The resources folder of this module's tests (where ExternalModels downloads into). */
  lazy val resourceDir: Os.Path = hamrDir / "sysml" / "pilot" / "jvm" / "src" / "test" / "resources"

  /** loonwerks/SysML-CASE's models (ExternalModels.sysmlCase). */
  lazy val sysmlCaseModels: Os.Path = ExternalModels.sysmlCase(resourceDir)

  /** The AADL working group's library, which SysML-CASE's listings were made with (ExternalModels.aadlRelease). */
  lazy val aadlReleaseDir: Os.Path = ExternalModels.aadlRelease(resourceDir)

  /** Compares, and fails if fewer than floor references, fewer than genFloor loaded elements' implied general types,
    * fewer than createdGenFloor created elements' implied general types, fewer than featuringFloor elements'
    * implicit featuring types, fewer than bindingFloor elements' implicit binding connectors, or fewer than
    * createdRefFloor created elements' references match (the counts reached so far, so that a change that makes
    * fewer match fails; raise them as more do). A created general type is compared by what it
    * is (a feature chain by its chaining features), and created elements by the ids PilotResolve gives them. The
    * set's files are in root, the AADL library's ("aadl:") in aadl: the one PilotResolve was given for the listing. */
  def compare(listing: Os.Path, root: Os.Path, floor: Int, genFloor: Int, createdGenFloor: Int, featuringFloor: Int,
              bindingFloor: Int, createdRefFloor: Int, aadl: Os.Path = aadlDir): Unit = {
    assert(listing.exists, s"$listing does not exist")
    val sets = readSets(listing)
    var total = 0
    var matched = 0
    var kinds = Predef.Map[Predef.String, (Int, Int)]() // kind -> (matched, total)
    var examples = Predef.Map[Predef.String, Vector[Predef.String]]()
    var whys = Predef.Map[(Predef.String, Predef.String), Int]()
    // KERML_RESOLVE_MISMATCHES=<file>: every mismatch is appended to it
    var allMismatches = Vector[Predef.String]()
    var missingFiles = 0
    var libNamesEdited = 0 // sets after whose resolution a library element's declared name was set or cleared
    var cycles = 0 // cyclic resolutions met (the pilot meets none)
    var evalErrors = Vector[Predef.String]() // what the evaluator could not do (Resolver.evalErrors)
    // implied general types: elements compared and matching, entries (the pilot's) and matching, mismatches by class
    var genElems = 0
    var genElemsMatched = 0
    var genEntries = 0
    var genEntriesMatched = 0
    var genByClass = Predef.Map[Predef.String, Int]()
    var createdElems = 0
    var createdElemsMatched = 0
    // created feature chains, on both sides, whose implied general type (their default, a subsetting of
    // Base::things) only one side has computed: the pilot computes it lazily, as removeUnnecessaryImplicitGeneralTypes
    // happens to ask, going through its HashMap of kinds in the hash order of their EClass objects; not compared
    var lazyChains = 0
    // created elements' references (R lines), both ways
    var refElems = 0
    var refElemsMatched = 0
    var refByClass = Predef.Map[Predef.String, Int]()
    // implicit featuring types (FeatureAdapter.implicitFeaturingTypes, in order), loaded and created elements
    var featElems = 0
    var featElemsMatched = 0
    var featByClass = Predef.Map[Predef.String, Int]()
    // implicit binding connectors (TypeAdapter's member ones, then feature ones), loaded and created elements
    var bindElems = 0
    var bindElemsMatched = 0
    var bindByClass = Predef.Map[Predef.String, Int]()
    var genExamples = Predef.Map[Predef.String, Vector[Predef.String]]()
    // the pilot's index provider is one per process: loaded in the first set, it stays for the next ones
    var indexLoaded: B = F
    val t0 = System.nanoTime()
    // time spent loading (parse, build, post-process) and resolving (Resolver.create and resolveFile), and with
    // KERML_RESOLVE_BENCH set, the most heap in use after a set is resolved (after a GC, with the set alive)
    var loadNs = 0L
    var resolveNs = 0L
    var maxHeap = 0L
    // the resolve time split: setup (the files kept, the prepared library, Resolver.createWith) and the resolveFile
    // calls, each as wall time and as this thread's CPU time; during the resolveFile calls, the JVM's GC collection
    // time and JIT compilation time (all threads; their sums over the JVM's collectors and compilers)
    val threads = java.lang.management.ManagementFactory.getThreadMXBean
    val gcBeans = java.lang.management.ManagementFactory.getGarbageCollectorMXBeans
    val jit = java.lang.management.ManagementFactory.getCompilationMXBean
    def gcMs: Long = { var t = 0L; gcBeans.forEach(b => t += scala.math.max(b.getCollectionTime, 0L)); t }
    var setupNs, setupCpuNs, filesNs, filesCpuNs, filesGcMs, filesJitMs = 0L
    val bench = System.getenv("KERML_RESOLVE_BENCH") != null
    // KERML_RESOLVE_WARMUP=<n>: every set is loaded and resolved n times first, untimed and unchecked (to time a
    // warmed-up JVM)
    val warmup = scala.Option(System.getenv("KERML_RESOLVE_WARMUP")).map(_.toInt).getOrElse(0)
    var warmIndexLoaded: B = F
    for (_ <- 0 until warmup; set <- sets) {
      val inputs = set.order.map { l =>
        val p = pathOf(root = root, aadl = aadl, label = l)
        Loader.Input(p.toUri, p.read, p.ext == String("sysml"))
      }
      val loaded = Loader.loadAll(cache, ISZ(inputs: _*), Z(Runtime.getRuntime.availableProcessors))
      val ok = set.order.indices.filter(i => loaded(i).fileOpt.nonEmpty)
      val r = resolverOf(labels = ok.map(set.order(_)), files = ok.map(i => loaded(i).fileOpt.get),
        isSysML = ok.map(i => inputs(i).isSysML), index = index, indexLoaded = warmIndexLoaded)
      val fileOf = ok.map(set.order(_)).zipWithIndex.toMap
      for ((f, _) <- set.files if fileOf.contains(f)) r.resolveFile(fileOf(f))
      warmIndexLoaded = r.indexLoaded
    }
    if (warmup > 0) println(s"   (after $warmup untimed rounds)")
    for (set <- sets) {
      val tl = System.nanoTime()
      // the set's files, in the pilot's order
      val inputs = set.order.map { l =>
        val p = pathOf(root = root, aadl = aadl, label = l)
        Loader.Input(p.toUri, p.read, p.ext == String("sysml")) // the URI decides whether the library index applies
      }
      val loaded = Loader.loadAll(cache, ISZ(inputs: _*), Z(Runtime.getRuntime.availableProcessors))
      val tr = System.nanoTime()
      val trCpu = threads.getCurrentThreadCpuTime
      loadNs += tr - tl
      val ok = set.order.indices.filter(i => loaded(i).fileOpt.nonEmpty)
      missingFiles += set.order.size - ok.size
      val r = resolverOf(labels = ok.map(set.order(_)), files = ok.map(i => loaded(i).fileOpt.get),
        isSysML = ok.map(i => inputs(i).isSysML), index = index, indexLoaded = indexLoaded)
      val labels = ok.map(set.order(_))
      val fileOf = labels.zipWithIndex.toMap
      val tf = System.nanoTime()
      val tfCpu = threads.getCurrentThreadCpuTime
      val tfGc = gcMs
      val tfJit = jit.getTotalCompilationTime
      for ((f, _) <- set.files if fileOf.contains(f)) r.resolveFile(fileOf(f))
      val te = System.nanoTime()
      filesNs += te - tf
      filesCpuNs += threads.getCurrentThreadCpuTime - tfCpu
      filesGcMs += gcMs - tfGc
      filesJitMs += jit.getTotalCompilationTime - tfJit
      setupNs += tf - tr
      setupCpuNs += tfCpu - trCpu
      resolveNs += te - tr
      if (!r.libNamesValid) libNamesEdited += 1
      if (bench) {
        System.gc()
        val rt = Runtime.getRuntime
        maxHeap = scala.math.max(maxHeap, rt.totalMemory - rt.freeMemory)
        assert(r.md.loaded >= 0) // keeps the resolver alive through the measurement
      }
      indexLoaded = r.indexLoaded
      cycles += r.cycles.toInt
      evalErrors ++= r.evalErrors.elements.map(_.value)
      val md = r.md
      def label(g: Z): Predef.String = {
        if (g < 0) "UNRESOLVED"
        else if (g >= md.loaded) s"(created ${g})"
        else { val k = md.fileOf(g).toInt; s"${labels(k)}#${(g - md.fileStart(k)).toInt}" }
      }
      // the references of a listed file HAMR does not load are all mismatches
      for ((f, elems) <- set.files if !fileOf.contains(f); (_, refs) <- elems; _ <- refs) {
        total += 1
        val (m, n) = kinds.getOrElse("(file not loaded)", (0, 0))
        kinds += "(file not loaded)" -> (m, n + 1)
      }
      // KERML_RESOLVE_DEBUG=<file label>#<element>,...: those elements' references, ours and the pilot's, our
      // implied general types and implicit featuring types, and whether the element was transformed
      for (d <- scala.Option(System.getenv("KERML_RESOLVE_DEBUG")).toSeq; item <- d.split(",")) {
        val Array(f, i) = item.split("#")
        if (fileOf.contains(f)) {
          val g = md.fileStart(fileOf(f)) + i.toInt
          val c = md.classOf(g)
          println(s"   DEBUG $item ${t.classes(c).name} (id $g)")
          for (((feature, index), target) <- set.files.toMap.getOrElse(f, Predef.Map[Int, Refs]()).getOrElse(i.toInt, Predef.Map())) {
            val fid = t.featureId(c, String(feature)).get
            val ns = md.refNumbers(g, fid)
            val ours = if (index < ns.size) { val x = r.links(ns(index)); if (x >= 0) label(x) else s"(state $x)" } else "(known)"
            println(s"      $feature[$index]: ours $ours, pilot $target")
          }
          println(s"      implied: ${Implied.state(r, g)}  ${Implied.implicitGeneralTypes(r, g).elements.map(label)}")
          println(s"      featuring: ${Featuring.implicitOf(r, g).elements.map(label)}; transformed: ${r.transformed.contains(g)}")
        }
      }
      // ids of created elements, as PilotResolve gives them: in a listed file, N<k> in containment pre-order; then
      // detached graphs found in implied general types (kinds by name), binding connectors (member, then feature)
      // and implicit featuring types, in the listed files' elements, then in the detached graphs found (their roots,
      // then their contents), each graph's elements by containment path
      val ourIds = scala.collection.mutable.LinkedHashMap[Z, Predef.String]()
      def preorder(g: Z): Vector[Z] = g +: md.children(g).elements.toVector.flatMap(preorder)
      val listedPreorders = for ((f, _) <- set.files if fileOf.contains(f)) yield {
        val pre = preorder(md.fileStart(fileOf(f)))
        var added = 0
        for (e <- pre if e >= md.loaded) { ourIds(e) = s"$f#N$added"; added += 1 }
        pre
      }
      val detachedQueue = scala.collection.mutable.ArrayBuffer[Z]()
      def ownedPath(x: Z, id: Predef.String): Unit = {
        ourIds(x) = id
        for (c <- md.children(x).elements) {
          val feature = md.containmentOf(c)
          val k = md.childrenOf(x, feature).elements.indexOf(c)
          ownedPath(c, s"$id/${t.features(feature).name.value}[$k]")
        }
      }
      def findDetached(g: Z): Unit = for (st <- r.implied.get(g).toIS.elements) {
        for (j <- (0 until st.kinds.size.toInt).sortBy(j => t.classes(st.kinds(j)).name.value);
             k <- 0 until st.generals(j).size.toInt) {
          val x = st.generals(j)(k)
          if (x >= md.loaded && !ourIds.contains(x) && md.containerOf(x) < 0 && md.fileOf(x) < 0) {
            ownedPath(x, s"H(${lbl(g)})G.${t.classes(st.kinds(j)).name.value}[$k]")
            detachedQueue += x
          }
        }
      }
      def findDetachedFeaturing(g: Z): Unit = {
        val ts = Featuring.implicitOf(r, g)
        for (k <- 0 until ts.size.toInt) {
          val x = ts(k)
          if (x >= md.loaded && !ourIds.contains(x) && md.containerOf(x) < 0 && md.fileOf(x) < 0) {
            ownedPath(x, s"H(${lbl(g)})T[$k]")
            detachedQueue += x
          }
        }
      }
      def findDetachedBindings(g: Z): Unit = {
        val (member, feature) = Connectors.bindingsOf(r, g)
        for ((slot, cs) <- Vector(("implicitMemberBindingConnectors", member), ("implicitFeatureBindingConnectors", feature));
             k <- 0 until cs.size.toInt) {
          val x = cs(k)
          if (x >= md.loaded && !ourIds.contains(x) && md.containerOf(x) < 0 && md.fileOf(x) < 0) {
            ownedPath(x, s"H(${lbl(g)})$slot[$k]")
            detachedQueue += x
          }
        }
      }
      def findAllDetached(g: Z): Unit = { findDetached(g); findDetachedBindings(g); findDetachedFeaturing(g) }
      def lbl(g: Z): Predef.String = if (g < 0) "UNRESOLVED" else ourIds.getOrElse(g, label(g))
      for (pre <- listedPreorders; e <- pre) findAllDetached(e)
      var qi = 0
      while (qi < detachedQueue.size) { preorder(detachedQueue(qi)).foreach(findAllDetached); qi += 1 }
      // what a general type or featuring type is: a created feature chain by its chaining features (two equivalent
      // chains can be created), else its id
      val pilotChainings: Predef.Map[Predef.String, Vector[Predef.String]] = set.created.toVector.
        filter { case (_, c) => c.cls == "FeatureChaining" }.groupBy(_._2.container).
        map { case (k, v) => k -> v.sortBy(_._2.index).map(_._1) }
      def pDesc(x: Predef.String, depth: Int): Predef.String = set.created.get(x) match {
        case scala.Some(c) if x.startsWith("H(") && depth < 8 => pilotChainings.get(x) match {
          case scala.Some(chs) =>
            chs.map(ch => pDesc(set.created(ch).refs.getOrElse(("chainingFeature", 0), "?"), depth + 1)).mkString("chain[", ",", "]")
          case _ => x
        }
        case _ => x
      }
      def oDesc(g: Z, depth: Int): Predef.String =
        if (g >= md.loaded && !lbl(g).contains("#N") && depth < 8) {
          val cs = Usages.chainingFeaturesOf(r, g)
          if (cs.nonEmpty) cs.elements.map(c => oDesc(c, depth + 1)).mkString("chain[", ",", "]")
          else lbl(g)
        } else lbl(g)
      // the default general type of a feature chain
      val thingsLabel = label(Implied.libraryType(r, ISZ(String("Base::things"))))
      def oursGens(g: Z): Vector[(Predef.String, Predef.String)] = r.implied.get(g) match {
        case Some(st) => (for (j <- 0 until st.kinds.size.toInt; x <- st.generals(j).elements)
          yield (t.classes(st.kinds(j)).name.value, oDesc(x, 0))).toVector.sorted
        case _ => Vector()
      }
      def compareGens(where: Predef.String, c: Predef.String, theirs0: Gens, ours: Vector[(Predef.String, Predef.String)],
                      isCreated: Boolean, isChain: Boolean): Unit = {
        val theirs = theirs0.map { case (kd, x) => (kd, pDesc(x, 0)) }.sorted
        if (isChain && theirs.isEmpty != ours.isEmpty && (theirs ++ ours) == Vector(("Subsetting", thingsLabel)))
          lazyChains += 1
        else if (theirs.nonEmpty || ours.nonEmpty) {
          if (isCreated) createdElems += 1
          else { genElems += 1; genEntries += theirs.size; genEntriesMatched += theirs.diff(theirs.diff(ours)).size }
          if (theirs == ours) { if (isCreated) createdElemsMatched += 1 else genElemsMatched += 1 }
          else {
            val key = if (isCreated) s"$c (created)" else c
            genByClass += key -> (genByClass.getOrElse(key, 0) + 1)
            val ex = genExamples.getOrElse(key, Vector())
            if (ex.size < 2) genExamples += key -> (ex :+ s"$where: ours ${ours.mkString(" ")}; pilot ${theirs.mkString(" ")}")
            allMismatches :+= s"${listing.name}\tG $key\t$where\tgenerals\tours ${ours.mkString(" ")}\tpilot ${theirs.mkString(" ")}"
          }
        }
      }
      // each loaded element's implied general types, as the pilot's adapters hold them after resolution (read
      // without computing more)
      for ((f, _) <- set.files if fileOf.contains(f)) {
        val k = fileOf(f)
        val pilotGens = set.gens.getOrElse(f, Predef.Map[Int, Gens]())
        for (i <- 0 until (md.fileStart(k + 1) - md.fileStart(k)).toInt) {
          val g = md.fileStart(k) + i
          compareGens(where = s"$f #$i", c = t.classes(md.classOf(g)).name.value, theirs0 = pilotGens.getOrElse(i, Vector()),
            ours = oursGens(g), isCreated = false, isChain = false)
        }
      }
      // implicit featuring types, in order, of loaded elements, then of created ones by id
      def compareFeaturing(where: Predef.String, c: Predef.String, theirs0: Vector[Predef.String], ours: Vector[Predef.String]): Unit = {
        val theirs = theirs0.map(x => pDesc(x, 0))
        if (theirs.nonEmpty || ours.nonEmpty) {
          featElems += 1
          if (theirs == ours) featElemsMatched += 1
          else {
            featByClass += c -> (featByClass.getOrElse(c, 0) + 1)
            allMismatches :+= s"${listing.name}\tT $c\t$where\tfeaturing\tours ${ours.mkString(" ")}\tpilot ${theirs.mkString(" ")}"
          }
        }
      }
      def oursFeaturing(g: Z): Vector[Predef.String] = Featuring.implicitOf(r, g).elements.toVector.map(x => oDesc(x, 0))
      // implicit binding connectors, by id
      def compareBindings(where: Predef.String, c: Predef.String, theirs: Vector[Predef.String], ours: Vector[Predef.String]): Unit = {
        if (theirs.nonEmpty || ours.nonEmpty) {
          bindElems += 1
          if (theirs == ours) bindElemsMatched += 1
          else {
            bindByClass += c -> (bindByClass.getOrElse(c, 0) + 1)
            allMismatches :+= s"${listing.name}\tB $c\t$where\tbindings\tours ${ours.mkString(" ")}\tpilot ${theirs.mkString(" ")}"
          }
        }
      }
      // a created element's references, by feature and index (an unresolved one, a name with no reference number, is
      // UNRESOLVED)
      def oursRefs(g: Z): Refs = {
        val c = md.classOf(g)
        (for (f <- t.classFeatures(c).elements if t.features(f).kind == FeatureKind.Ref && t.storedFeature(c, f) == f;
              rs = md.refsOf(g, f); i <- 0 until rs.size.toInt)
          yield (t.features(f).name.value, i) -> (rs(i) match {
            case x: Ref.Known => lbl(x.target)
            case _ => "UNRESOLVED"
          })).toMap
      }
      def compareRefs(where: Predef.String, c: Predef.String, theirs: Refs, ours: Refs): Unit = {
        if (theirs.nonEmpty || ours.nonEmpty) {
          refElems += 1
          if (theirs == ours) refElemsMatched += 1
          else {
            refByClass += c -> (refByClass.getOrElse(c, 0) + 1)
            allMismatches :+= s"${listing.name}\tR $c (created)\t$where\treferences\tours ${ours.toVector.sorted.mkString(" ")}\tpilot ${theirs.toVector.sorted.mkString(" ")}"
          }
        }
      }
      def oursBindings(g: Z): Vector[Predef.String] = {
        val (member, feature) = Connectors.bindingsOf(r, g)
        member.elements.toVector.map(x => s"member:${lbl(x)}") ++ feature.elements.toVector.map(x => s"feature:${lbl(x)}")
      }
      for ((f, _) <- set.files if fileOf.contains(f)) {
        val k = fileOf(f)
        val pilotFeaturing = set.featuring.getOrElse(f, Predef.Map[Int, Vector[Predef.String]]())
        for (i <- 0 until (md.fileStart(k + 1) - md.fileStart(k)).toInt) {
          val g = md.fileStart(k) + i
          compareFeaturing(where = s"$f #$i", c = t.classes(md.classOf(g)).name.value,
            theirs0 = pilotFeaturing.getOrElse(i, Vector()), ours = oursFeaturing(g))
        }
        val pilotBindings = set.bindings.getOrElse(f, Predef.Map[Int, Vector[Predef.String]]())
        for (i <- 0 until (md.fileStart(k + 1) - md.fileStart(k)).toInt) {
          val g = md.fileStart(k) + i
          compareBindings(where = s"$f #$i", c = t.classes(md.classOf(g)).name.value,
            theirs = pilotBindings.getOrElse(i, Vector()), ours = oursBindings(g))
        }
      }
      // each created element's, by id (one the other side does not have has none)
      val ourById = ourIds.map { case (g, id) => id -> g }
      for (id <- (set.created.keySet.filter(id => fileOf.contains(id.split("#N")(0)) || id.startsWith("H(")) ++ ourById.keySet).toVector.sorted) {
        val g = ourById.get(id)
        val c = g.map(x => t.classes(md.classOf(x)).name.value).orElse(set.created.get(id).map(_.cls)).getOrElse("?")
        compareGens(where = id, c = c, theirs0 = set.created.get(id).map(_.gens).getOrElse(Vector()),
          ours = g.map(oursGens).getOrElse(Vector()), isCreated = true,
          isChain = set.created.contains(id) && g.exists(x => Usages.chainingFeaturesOf(r, x).nonEmpty))
        compareFeaturing(where = id, c = s"$c (created)", theirs0 = set.created.get(id).map(_.featuring).getOrElse(Vector()),
          ours = g.map(oursFeaturing).getOrElse(Vector()))
        compareBindings(where = id, c = s"$c (created)", theirs = set.created.get(id).map(_.bindings).getOrElse(Vector()),
          ours = g.map(oursBindings).getOrElse(Vector()))
        compareRefs(where = id, c = c, theirs = set.created.get(id).map(_.refs).getOrElse(Predef.Map()),
          ours = g.map(oursRefs).getOrElse(Predef.Map()))
      }
      for ((f, elems) <- set.files if fileOf.contains(f); (i, refs) <- elems; ((feature, index), target) <- refs) {
        val k = fileOf(f)
        val g = md.fileStart(k) + i
        val c = md.classOf(g)
        val kind = s"${t.classes(c).name}.$feature"
        val ours: Predef.String = t.featureId(c, String(feature)) match {
          case Some(fid) =>
            val rs = md.refsOf(g, fid)
            val ns = md.refNumbers(g, fid)
            if (index >= rs.size) "(no reference)"
            else rs(index) match {
              case x: Ref.Known => label(x.target)
              case _ =>
                // a failed link is UNRESOLVED, as the pilot's proxy after resolution; one never tried is not
                if (index >= ns.size) "?"
                else { val s = r.links(ns(index)); if (s >= 0) label(s) else if (s == Resolver.Failed) "UNRESOLVED" else s"(link state $s)" }
            }
          case _ => "(no feature)"
        }
        total += 1
        val (m, n) = kinds.getOrElse(kind, (0, 0))
        if (ours == target) { matched += 1; kinds += kind -> (m + 1, n + 1) }
        else {
          kinds += kind -> (m, n + 1)
          val why = if (ours == "UNRESOLVED") "ours unresolved" else if (target == "UNRESOLVED") "pilot's unresolved" else "other target"
          whys += (kind, why) -> (whys.getOrElse((kind, why), 0) + 1)
          allMismatches :+= s"${listing.name}\t$kind\t$f #$i\t$feature[$index]\tours $ours\tpilot $target"
          val ex = examples.getOrElse(kind, Vector())
          if (ex.size < 3) examples += kind -> (ex :+ s"$f #$i: ours $ours, pilot $target")
        }
      }
    }
    println(f"${listing.name}: ${sets.size} sets, $total references, $matched match (${100.0 * matched / scala.math.max(total, 1)}%.1f%%); $missingFiles files HAMR does not load; $cycles cyclic resolutions; ${(System.nanoTime() - t0) / 1e9}%.1f s (load ${loadNs / 1e9}%.1f s, resolve ${resolveNs / 1e9}%.1f s); library prepared $preparations times so far, its names edited in $libNamesEdited sets")
    println(f"   resolve: setup ${setupNs / 1e9}%.2f s (CPU ${setupCpuNs / 1e9}%.2f s); resolveFile ${filesNs / 1e9}%.2f s (CPU ${filesCpuNs / 1e9}%.2f s), meanwhile GC ${filesGcMs / 1e3}%.2f s, JIT compiling ${filesJitMs / 1e3}%.2f s")
    if (bench) println(f"   most heap in use after a set is resolved: ${maxHeap / 1048576.0}%.0f MiB")
    for ((k, (m, n)) <- kinds.toSeq.sortBy { case (_, (m, n)) => -(n - m) }.take(25) if n > m) {
      val split = whys.filter(_._1._1 == k).map { case ((_, w), c) => s"$c $w" }.toSeq.sorted.mkString(", ")
      println(f"   $k: $m of $n ($split)")
      for (e <- examples.getOrElse(k, Vector())) println(s"      $e")
    }
    if (evalErrors.nonEmpty) println(s"   evaluation errors: ${evalErrors.size} (${evalErrors.distinct.take(5).mkString("; ")})")
    assert(evalErrors.isEmpty, s"${listing.name}: the evaluator could not do ${evalErrors.distinct.mkString("; ")}")
    println(f"   implied general types: $genElemsMatched of $genElems elements match ($genEntriesMatched of $genEntries of the pilot's entries); created elements: $createdElemsMatched of $createdElems match ($lazyChains feature chains computed on one side only, not compared)")
    for ((c, n) <- genByClass.toSeq.sortBy(-_._2).take(15)) {
      println(s"      $c: $n elements differ")
      for (e <- genExamples.getOrElse(c, Vector())) println(s"         $e")
    }
    println(f"   implicit featuring types: $featElemsMatched of $featElems elements match")
    for ((c, n) <- featByClass.toSeq.sortBy(-_._2).take(8)) println(s"      $c: $n elements differ")
    println(f"   implicit binding connectors: $bindElemsMatched of $bindElems elements match")
    for ((c, n) <- bindByClass.toSeq.sortBy(-_._2).take(8)) println(s"      $c: $n elements differ")
    println(f"   created elements' references: $refElemsMatched of $refElems elements match")
    for ((c, n) <- refByClass.toSeq.sortBy(-_._2).take(8)) println(s"      $c: $n elements differ")
    for (out <- scala.Option(System.getenv("KERML_RESOLVE_MISMATCHES")))
      java.nio.file.Files.write(java.nio.file.Paths.get(out), allMismatches.asJava.asInstanceOf[java.util.List[Predef.String]],
        java.nio.charset.StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
    if (matched > floor) println(s"   ($matched match, more than the floor $floor: raise it)")
    assert(matched >= floor, s"${listing.name}: $matched match, fewer than $floor")
    if (genElemsMatched > genFloor) println(s"   ($genElemsMatched elements' implied general types match, more than the floor $genFloor: raise it)")
    assert(genElemsMatched >= genFloor, s"${listing.name}: $genElemsMatched elements' implied general types match, fewer than $genFloor")
    if (createdElemsMatched > createdGenFloor) println(s"   ($createdElemsMatched created elements' implied general types match, more than the floor $createdGenFloor: raise it)")
    assert(createdElemsMatched >= createdGenFloor, s"${listing.name}: $createdElemsMatched created elements' implied general types match, fewer than $createdGenFloor")
    if (featElemsMatched > featuringFloor) println(s"   ($featElemsMatched elements' implicit featuring types match, more than the floor $featuringFloor: raise it)")
    assert(featElemsMatched >= featuringFloor, s"${listing.name}: $featElemsMatched elements' implicit featuring types match, fewer than $featuringFloor")
    if (bindElemsMatched > bindingFloor) println(s"   ($bindElemsMatched elements' implicit binding connectors match, more than the floor $bindingFloor: raise it)")
    assert(bindElemsMatched >= bindingFloor, s"${listing.name}: $bindElemsMatched elements' implicit binding connectors match, fewer than $bindingFloor")
    if (refElemsMatched > createdRefFloor) println(s"   ($refElemsMatched created elements' references match, more than the floor $createdRefFloor: raise it)")
    assert(refElemsMatched >= createdRefFloor, s"${listing.name}: $refElemsMatched created elements' references match, fewer than $createdRefFloor")
  }

  def dumps: scala.Option[Os.Path] = {
    val r = scala.Option(System.getenv("KERML_PILOT_DUMPS")).map(d => Os.path(d))
    if (r.isEmpty) println("skipped: KERML_PILOT_DUMPS is not set")
    r
  }
}

/** The pilot's listings of its files in sorted order (<name>-resolved.txt), compared with the port's resolution in
  * the same order (ResolveComparison). */
class ResolveCompareTest extends TestSuite with ResolveComparison {

  "the standard library's references resolve as in the pilot" in {
    for (d <- dumps) compare(listing = d / "library-resolved.txt", root = pilotDir / "sysml.library",
      floor = 31921, genFloor = 36121, createdGenFloor = 44742, featuringFloor = 70224, bindingFloor = 12054,
      createdRefFloor = 46226)
  }

  "the KerML examples' references resolve as in the pilot" in {
    for (d <- dumps) compare(listing = d / "kerml-resolved.txt", root = pilotDir / "kerml",
      floor = 3234, genFloor = 2726, createdGenFloor = 1815, featuringFloor = 3748, bindingFloor = 466,
      createdRefFloor = 2071)
  }

  "the SysML examples' references resolve as in the pilot" in {
    for (d <- dumps) compare(listing = d / "sysml-resolved.txt", root = pilotDir / "sysml",
      floor = 16866, genFloor = 25427, createdGenFloor = 24810, featuringFloor = 40500, bindingFloor = 6426,
      createdRefFloor = 33891)
  }

  "HAMR's code generator models' references resolve as in the pilot" in {
    for (d <- dumps if (d / "codegen-resolved.txt").exists)
      compare(listing = d / "codegen-resolved.txt",
        root = hamrDir / "codegen" / "jvm" / "src" / "test" / "resources" / "models", floor = 13229, genFloor = 9268,
        createdGenFloor = 6268, featuringFloor = 13423, bindingFloor = 1585, createdRefFloor = 15008)
  }

  "the hand-written models' references resolve as in the pilot" in {
    // constructs the other sets do not exercise (pilot/jvm/src/test/resources/models)
    for (d <- dumps)
      compare(listing = d / "handwritten-resolved.txt",
        root = hamrDir / "sysml" / "pilot" / "jvm" / "src" / "test" / "resources" / "models", floor = 111, genFloor = 192,
        createdGenFloor = 149, featuringFloor = 260, bindingFloor = 37, createdRefFloor = 216)
  }

  "the evaluation models' references resolve as in the pilot" in {
    // package filters and semantic metadata (pilot/jvm/src/test/resources/evaluation)
    for (d <- dumps)
      compare(listing = d / "evaluation-resolved.txt",
        root = hamrDir / "sysml" / "pilot" / "jvm" / "src" / "test" / "resources" / "evaluation", floor = 143,
        genFloor = 339, createdGenFloor = 447, featuringFloor = 625, bindingFloor = 117, createdRefFloor = 464)
  }

  "HAMR's front end models' references resolve as in the pilot" in {
    for (d <- dumps if (d / "frontend-resolved.txt").exists)
      compare(listing = d / "frontend-resolved.txt",
        root = hamrDir / "sysml" / "frontend" / "jvm" / "src" / "test" / "resources" / "models", floor = 24426,
        genFloor = 30956, createdGenFloor = 27627, featuringFloor = 47634, bindingFloor = 7131,
        createdRefFloor = 39848)
  }

  "loonwerks' SysML-CASE models' references resolve as in the pilot" in {
    // native GUMBO and CASE's libraries, with the AADL working group's library (both downloaded: ExternalModels)
    for (d <- dumps if (d / "sysmlcase-resolved.txt").exists)
      compare(listing = d / "sysmlcase-resolved.txt", root = sysmlCaseModels, floor = 2854, genFloor = 4866,
        createdGenFloor = 6572, featuringFloor = 9250, bindingFloor = 1796, createdRefFloor = 7410, aadl = aadlReleaseDir)
  }
}
