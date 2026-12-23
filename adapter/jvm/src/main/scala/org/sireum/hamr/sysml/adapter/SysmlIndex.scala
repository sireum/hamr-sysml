// #Sireum
package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.{SourceText, Span}
import org.sireum.hamr.codegen.common.parsers.gumbo.{GumboAnnex, GumboClause, GumboDialect, GumboSyntax}
import org.sireum.hamr.codegen.common.parsers.rust.{ChainIndex, SpanTree}
import org.sireum.hamr.ir.{GclLib, GclSubclause, SysmlAst}
import org.sireum.message.{Position, Reporter}

@enum object SysmlSymbolKind {
  "Package"
  "PartDefinition"
  "PortDefinition"
  "ConnectionDefinition"
  "AttributeDefinition"
  "InterfaceDefinition"
  "AllocationDefinition"
  "EnumerationDefinition"
  "MetadataDefinition"
  "PartUsage"
  "PortUsage"
  "ConnectionUsage"
  "AttributeUsage"
  "ItemUsage"
  "ReferenceUsage"
  "AllocationUsage"
  // `language "GUMBO" /*{ … }*/` holding a subclause
  "GumboSubclause"
  // `language "GUMBO" /*{ library … }*/`
  "GumboLibrary"
}

// One declaration of a SysML file (`RobustParsers-requirements.md` §7.11). `name` is its declared name as written
// (an unrestricted name with its quotes; `GUMBO` for an annex; empty for an unnamed usage, or a short name alone,
// written `<n>`, when there is no name), at `nameSpanOpt`; `qualifiedName` joins the names of its owners and its own
// with `::`. `span` is the whole declaration in the source, from its first token through the end of its last (a
// definition or usage through its `}` or `;`; an annex from `language` through `}*/`); `bodySpanOpt` is an annex's
// text between `/*{` and `}*/`. `owner` is the declaration it is in, -1 at file level (an annex in the
// annotations of an import or alias: the declaration holding that import or alias). `direction` is a usage's
// `in`, `out`, or `inout` (empty if none); `typeName` what a usage is typed by (`: T`, its first typing, `::`-joined;
// empty if none). `uncertain` marks a declaration whose front-end position did not normalize (`SysmlIndex.anomalies`
// says why), whose span is then the front end's as given.
@datatype class SysmlSymbol(val id: Z,
                            val kind: SysmlSymbolKind.Type,
                            val name: String,
                            val qualifiedName: String,
                            val nameSpanOpt: Option[Span],
                            val span: Span,
                            val bodySpanOpt: Option[Span],
                            val owner: Z,
                            val direction: String,
                            val typeName: String,
                            val uncertain: B) {

  @strictpure def isDefinition: B =
    kind == SysmlSymbolKind.PartDefinition || kind == SysmlSymbolKind.PortDefinition ||
      kind == SysmlSymbolKind.ConnectionDefinition || kind == SysmlSymbolKind.AttributeDefinition ||
      kind == SysmlSymbolKind.InterfaceDefinition || kind == SysmlSymbolKind.AllocationDefinition ||
      kind == SysmlSymbolKind.EnumerationDefinition || kind == SysmlSymbolKind.MetadataDefinition

  @strictpure def isUsage: B =
    kind == SysmlSymbolKind.PartUsage || kind == SysmlSymbolKind.PortUsage || kind == SysmlSymbolKind.ConnectionUsage ||
      kind == SysmlSymbolKind.AttributeUsage || kind == SysmlSymbolKind.ItemUsage ||
      kind == SysmlSymbolKind.ReferenceUsage || kind == SysmlSymbolKind.AllocationUsage

  @strictpure def isAnnex: B = kind == SysmlSymbolKind.GumboSubclause || kind == SysmlSymbolKind.GumboLibrary
}

/** The index of one SysML file that hamr/sysml's front end accepted (§7.11): its declarations with exact spans, and
  * each GUMBO annex re-read by the GUMBO structure parser in its SysML dialect, by the id of its annex symbol (in
  * increasing order). Names compare as written (SysML is case-sensitive). Lookups return candidates in source order
  * (duplicates included: §4).
  *
  * The counts for criterion 2 on the AST: `nodes` (the front end's declarations, comments, imports, and aliases the
  * walk met), `nodesWithoutPosition` (those with no position, not indexed), `others` (comments, documentation,
  * textual representations, imports, aliases, and metadata placeholders: met, not indexed). `anomalies` lists each
  * front-end position that did not normalize (by offset), the declaration then `uncertain`. `lexErrors` counts this
  * adapter's own lexical errors (none in a file the front end accepts when its lexer errors are reported);
  * `gumboErrors` the GUMBO re-scan's. */
@datatype class SysmlIndex(val source: SourceText,
                           val tokens: SysmlTokens,
                           val symbols: ISZ[SysmlSymbol],
                           val gumbo: ISZ[(Z, GumboAnnex)],
                           val nodes: Z,
                           val nodesWithoutPosition: Z,
                           val others: Z,
                           val anomalies: ISZ[(Z, String)],
                           val gumboErrors: Z) {

  @strictpure def lexErrors: Z = tokens.errors.size

  @strictpure def errorCount: Z = lexErrors + gumboErrors

  /** the GUMBO annex of annex symbol `annexId` (`gumbo` is in increasing symbol order: a binary search) */
  @pure def gumboOf(annexId: Z): Option[GumboAnnex] = {
    var lo: Z = 0
    var hi: Z = gumbo.size
    while (lo < hi) {
      val mid = (lo + hi) / 2
      if (gumbo(mid)._1 < annexId) {
        lo = mid + 1
      } else {
        hi = mid
      }
    }
    return if (lo < gumbo.size && gumbo(lo)._1 == annexId) Some(gumbo(lo)._2) else None()
  }

  /** the GUMBO annexes owned by `ownerId` (a part definition's subclauses, a package's libraries) */
  @pure def annexes(ownerId: Z): ISZ[SysmlSymbol] = {
    return owned(ownerId, (k: SysmlSymbolKind.Type) => k == SysmlSymbolKind.GumboSubclause ||
      k == SysmlSymbolKind.GumboLibrary)
  }

  /** the GUMBO clauses whose own id is `id` (as `GumboAnnex.clause`) in the GUMBO annexes of `ownerId`, in source order */
  @pure def gumboClause(ownerId: Z, id: String): ISZ[GumboClause] = {
    var r = ISZ[GumboClause]()
    for (a <- annexes(ownerId)) {
      gumboOf(a.id) match {
        case Some(g) => r = r ++ g.clause(id)
        case _ =>
      }
    }
    return r
  }

  @memoize def byName: ChainIndex = {
    return ChainIndex.create(for (s <- symbols) yield s.name.hash)
  }

  @memoize def byOwner: ChainIndex = {
    return ChainIndex.create(for (s <- symbols) yield s.owner)
  }

  /** the symbols named `name`, of the kinds `ok`, in source order */
  @pure def named(name: String, ok: SysmlSymbolKind.Type => B @pure): ISZ[SysmlSymbol] = {
    val r = Buffer.create[SysmlSymbol]()
    val ix = byName
    var k = ix.first(name.hash)
    while (k >= 0) {
      val s = symbols(k)
      if (s.name == name && ok(s.kind)) {
        r.append(s)
      }
      k = ix.nexts(k)
    }
    return r.toIS
  }

  /** the symbols owned by `owner`, of the kinds `ok`, in source order */
  @pure def owned(owner: Z, ok: SysmlSymbolKind.Type => B @pure): ISZ[SysmlSymbol] = {
    val r = Buffer.create[SysmlSymbol]()
    val ix = byOwner
    var k = ix.first(owner)
    while (k >= 0) {
      val s = symbols(k)
      if (s.owner == owner && ok(s.kind)) {
        r.append(s)
      }
      k = ix.nexts(k)
    }
    return r.toIS
  }

  /** the symbols, of the kinds `ok`, whose qualified name is `qualifiedName` or ends with `::qualifiedName` (`T`,
    * `P::T`, `P::T::p`; a `::` inside an unrestricted name `'…'` does not separate) */
  @pure def qualified(qualifiedName: String, ok: SysmlSymbolKind.Type => B @pure): ISZ[SysmlSymbol] = {
    val last = SysmlIndex.lastSegment(qualifiedName)
    val suffix = st"::$qualifiedName".render
    return for (s <- named(last, ok) if s.qualifiedName == qualifiedName || ops.StringOps(s.qualifiedName).endsWith(suffix)) yield s
  }

  @pure def packageNamed(qualifiedName: String): ISZ[SysmlSymbol] = {
    return qualified(qualifiedName, (k: SysmlSymbolKind.Type) => k == SysmlSymbolKind.Package)
  }

  /** the definitions (part, port, connection, attribute, …) named `qualifiedName` */
  @pure def definition(qualifiedName: String): ISZ[SysmlSymbol] = {
    return for (s <- qualified(qualifiedName, (k: SysmlSymbolKind.Type) => T) if s.isDefinition) yield s
  }

  /** the usages (parts, ports, connections, attributes, …) of `ownerId`, in source order */
  @pure def usages(ownerId: Z): ISZ[SysmlSymbol] = {
    return for (s <- owned(ownerId, (k: SysmlSymbolKind.Type) => T) if s.isUsage) yield s
  }

  @pure def usage(ownerId: Z, name: String): ISZ[SysmlSymbol] = {
    return for (s <- usages(ownerId) if s.name == name) yield s
  }

  @memoize def extents: SpanTree = {
    return SpanTree.create(for (s <- symbols) yield s.span)
  }

  /** the innermost declaration whose span contains `offset` */
  @pure def symbolAt(offset: Z): Option[SysmlSymbol] = {
    val k = extents.innermost(offset)
    return if (k < 0) None() else Some(symbols(k))
  }
}

object SysmlIndex {

  val kind: String = "SysmlAdapter"

  /** The index of `top`, the front end's AST of `source` (which it accepted). GUMBO re-scan errors go to `reporter`. */
  def build(source: SourceText, top: SysmlAst.TopUnit, reporter: Reporter): SysmlIndex = {
    val b = SysmlIndexer(source = source, tokens = SysmlLexer.lex(source), symbols = Buffer.create[SysmlSymbol](),
      gumbo = Buffer.create[(Z, GumboAnnex)](), anomalies = Buffer.create[(Z, String)](), nodes = 0,
      nodesWithoutPosition = 0, others = 0, gumboErrors = 0)
    for (e <- top.packageBodyElements) {
      b.node(e, -1, "", reporter)
    }
    return SysmlIndex(source = source, tokens = b.tokens, symbols = b.symbols.toIS, gumbo = b.gumbo.toIS,
      nodes = b.nodes, nodesWithoutPosition = b.nodesWithoutPosition, others = b.others, anomalies = b.anomalies.toIS,
      gumboErrors = b.gumboErrors)
  }

  /** The front end's position `pos` as a span of `source` ending at its last token's end (§7.11 span normalization),
    * whether it normalized, and why not. The front end writes positions three ways (`SysMLAstBuilder.toPosOpt`,
    * `toPosOptT`, `SlangUtil.mergePos`), told apart by their end line and column (0-based columns):
    *  - at the span's last character: a terminal, or a position merged with one (`mergePos` keeps the second part's
    *    end): kept, if a token ends there;
    *  - at the last token's first line, its start column plus its length less one: `toPosOptT`'s end for a token that
    *    spans lines (an unrestricted name), alone or as a merged position's second part (`mergePos` copies it): kept;
    *  - at the start of the span's end, where a token starts: a rule context, which runs from its first token's start to
    *    its last token's start (a one-token context has length 0), extended through that token.
    *
    * Anything else is not normalized, the span kept as given: a beginning whose line and column disagree with its
    * offset, a beginning not at a token start, an end at neither form, or an end inside a token. */
  @pure def normalize(source: SourceText, tokens: SysmlTokens, pos: Position): (Span, B, String) = {
    val offset = pos.offset
    val stop = offset + pos.length
    val asGiven = Span(offset, pos.length)
    if (offset < 0 || stop > source.size || source.lineOf(offset) != pos.beginLine ||
      source.columnOf(offset) != pos.beginColumn + 1) {
      return (asGiven, F, s"line ${pos.beginLine} and column ${pos.beginColumn} (0-based) do not match offset $offset")
    }
    val k = tokens.indexAt(offset)
    if (k < 0) {
      return (asGiven, F, s"offset $offset is not the start of a token")
    }
    if (pos.length > 0 && source.lineOf(stop - 1) == pos.endLine && source.columnOf(stop - 1) == pos.endColumn + 1) {
      if (tokens.endsAt(stop) < 0) {
        return (asGiven, F, s"the position at $offset ends inside a token ($stop)")
      }
      return (asGiven, T, "")
    }
    val kl = tokens.endsAt(stop)
    if (pos.length > 0 && kl >= 0 && pos.endLine == source.lineOf(tokens.starts(kl)) &&
      pos.endColumn == source.columnOf(tokens.starts(kl)) - 1 + (tokens.ends(kl) - tokens.starts(kl)) - 1) {
      return (asGiven, T, "")
    }
    if (stop < source.size && source.lineOf(stop) == pos.endLine && source.columnOf(stop) == pos.endColumn + 1) {
      val ks = tokens.indexAt(stop)
      if (ks < 0) {
        return (asGiven, F, s"the context at $offset does not end at the start of a token ($stop)")
      }
      return (Span(offset, tokens.ends(ks) - offset), T, "")
    }
    return (asGiven, F, s"the end of the position at $offset (line ${pos.endLine}, column ${pos.endColumn}, 0-based) is neither its last character nor the start of its last token")
  }

  /** the last segment of a qualified name: what follows its last `::` outside an unrestricted name `'…'` (whose
    * escapes `\'` and `\\` are skipped), or all of it */
  @pure def lastSegment(qualifiedName: String): String = {
    val cis = conversions.String.toCis(qualifiedName)
    var quoted = F
    var start: Z = 0
    var i: Z = 0
    while (i < cis.size) {
      val c = cis(i)
      if (quoted && c == '\\' && i + 1 < cis.size) {
        i = i + 2
      } else {
        if (c == '\'') {
          quoted = !quoted
        } else if (!quoted && c == ':' && i + 1 < cis.size && cis(i + 1) == ':') {
          start = i + 2
          i = i + 1
        }
        i = i + 1
      }
    }
    return ops.StringOps.Ext.nativeSubstring(cis, start, cis.size)
  }

  @strictpure def directionText(d: Option[SysmlAst.FeatureDirection.Type]): String =
    if (d.isEmpty) "" else if (d.get == SysmlAst.FeatureDirection.In) "in"
    else if (d.get == SysmlAst.FeatureDirection.Out) "out" else "inout"

  @strictpure def nameText(n: SysmlAst.Name): String = st"${(for (i <- n.ids) yield i.value, "::")}".render

  /** the first typing (`: T`) among `specs` */
  @pure def typingOf(specs: ISZ[SysmlAst.FeatureSpecialization]): String = {
    for (s <- specs) {
      s match {
        case t: SysmlAst.TypingsSpecialization if t.names.nonEmpty => return nameText(t.names(0))
        case _ =>
      }
    }
    return ""
  }
}

@record class SysmlIndexer(val source: SourceText,
                           val tokens: SysmlTokens,
                           val symbols: Buffer[SysmlSymbol],
                           val gumbo: Buffer[(Z, GumboAnnex)],
                           val anomalies: Buffer[(Z, String)],
                           var nodes: Z,
                           var nodesWithoutPosition: Z,
                           var others: Z,
                           var gumboErrors: Z) {

  /** the normalized span of `posOpt` and whether it normalized (an anomaly is recorded if not); `None()` (counted) if
    * there is no position */
  def spanOf(posOpt: Option[Position]): Option[(Span, B)] = {
    posOpt match {
      case Some(p) =>
        val (sp, ok, why) = SysmlIndex.normalize(source, tokens, p)
        if (!ok) {
          anomalies.append((p.offset, why))
        }
        return Some((sp, ok))
      case _ =>
        nodesWithoutPosition = nodesWithoutPosition + 1
        return None()
    }
  }

  /** adds the declaration `kind` identified by `idOpt` at `posOpt` (if it has a position); its id, or -1 */
  def add(kind: SysmlSymbolKind.Type, idOpt: Option[SysmlAst.Identification], posOpt: Option[Position], owner: Z,
          ownerName: String, direction: String, typeName: String): Z = {
    nodes = nodes + 1
    spanOf(posOpt) match {
      case Some((span, ok)) =>
        var name: String = ""
        var nameSpanOpt: Option[Span] = None()
        idOpt match {
          case Some(ident) =>
            val nid: Option[SysmlAst.Id] = if (ident.name.nonEmpty) ident.name else ident.shortName
            nid match {
              case Some(n) =>
                name = if (ident.name.nonEmpty) n.value else st"<${n.value}>".render
                n.attr.posOpt match {
                  case Some(np) =>
                    val (ns, nok, why) = SysmlIndex.normalize(source, tokens, np)
                    if (!nok) {
                      anomalies.append((np.offset, why))
                    }
                    nameSpanOpt = Some(ns)
                  case _ =>
                }
              case _ =>
            }
          case _ =>
        }
        val id = symbols.size
        val qn: String = if (ownerName == "") name else st"$ownerName::$name".render
        symbols.append(SysmlSymbol(id = id, kind = kind, name = name, qualifiedName = qn, nameSpanOpt = nameSpanOpt,
          span = span, bodySpanOpt = None(), owner = owner, direction = direction, typeName = typeName, uncertain = !ok))
        return id
      case _ => return -1
    }
  }

  def items(es: ISZ[SysmlAst.DefinitionBodyItem], owner: Z, ownerName: String, reporter: Reporter): Unit = {
    for (e <- es) {
      node(e, owner, ownerName, reporter)
    }
  }

  def definition(kind: SysmlSymbolKind.Type, idOpt: Option[SysmlAst.Identification], posOpt: Option[Position],
                 body: ISZ[SysmlAst.DefinitionBodyItem], owner: Z, ownerName: String, reporter: Reporter): Unit = {
    val id = add(kind = kind, idOpt = idOpt, posOpt = posOpt, owner = owner, ownerName = ownerName, direction = "",
      typeName = "")
    if (id >= 0) {
      items(body, id, symbols.data(id).qualifiedName, reporter)
    } else {
      items(body, owner, ownerName, reporter)
    }
  }

  def usage(kind: SysmlSymbolKind.Type, c: SysmlAst.CommonUsageElements, direction: String, owner: Z,
            ownerName: String, reporter: Reporter): Unit = {
    val id = add(kind = kind, idOpt = c.identification, posOpt = c.attr.posOpt, owner = owner, ownerName = ownerName,
      direction = direction, typeName = SysmlIndex.typingOf(c.specializations))
    if (id >= 0) {
      items(c.definitionBodyItems, id, symbols.data(id).qualifiedName, reporter)
    } else {
      items(c.definitionBodyItems, owner, ownerName, reporter)
    }
  }

  @strictpure def occurrenceDirection(p: SysmlAst.OccurrenceUsagePrefix): String = p match {
    case b: SysmlAst.OccurrenceBasicUsagePrefix => SysmlIndex.directionText(b.refPrefix.direction)
    case _ => ""
  }

  def node(e: SysmlAst.AttrNode, owner: Z, ownerName: String, reporter: Reporter): Unit = {
    e match {
      case p: SysmlAst.Package =>
        val id = add(kind = SysmlSymbolKind.Package, idOpt = p.identification, posOpt = p.posOpt, owner = owner,
          ownerName = ownerName, direction = "", typeName = "")
        val (o, on): (Z, String) = if (id >= 0) (id, symbols.data(id).qualifiedName) else (owner, ownerName)
        for (pe <- p.packageElements) {
          node(pe, o, on, reporter)
        }
      case d: SysmlAst.PartDefinition =>
        definition(SysmlSymbolKind.PartDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName, reporter)
      case d: SysmlAst.PortDefinition =>
        definition(SysmlSymbolKind.PortDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName, reporter)
      case d: SysmlAst.ConnectionDefinition =>
        definition(SysmlSymbolKind.ConnectionDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName,
          reporter)
      case d: SysmlAst.AttributeDefinition =>
        definition(SysmlSymbolKind.AttributeDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName,
          reporter)
      case d: SysmlAst.InterfaceDefinition =>
        definition(SysmlSymbolKind.InterfaceDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName,
          reporter)
      case d: SysmlAst.AllocationDefinition =>
        definition(SysmlSymbolKind.AllocationDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName,
          reporter)
      case d: SysmlAst.MetadataDefinition =>
        definition(SysmlSymbolKind.MetadataDefinition, d.identification, d.posOpt, d.bodyItems, owner, ownerName,
          reporter)
      case d: SysmlAst.EnumerationDefinition =>
        // (its values are not indexed; their bodies and its annotations are walked)
        val id = add(kind = SysmlSymbolKind.EnumerationDefinition, idOpt = d.identification, posOpt = d.posOpt,
          owner = owner, ownerName = ownerName, direction = "", typeName = "")
        val (o, on): (Z, String) = if (id >= 0) (id, symbols.data(id).qualifiedName) else (owner, ownerName)
        for (a <- d.annotations) {
          node(a, o, on, reporter)
        }
        for (v <- d.enumValues) {
          items(v.definitionBodyItems, o, on, reporter)
        }
      case u: SysmlAst.PartUsage =>
        usage(SysmlSymbolKind.PartUsage, u.commonUsageElements, occurrenceDirection(u.occurrenceUsagePrefix), owner,
          ownerName, reporter)
      case u: SysmlAst.PortUsage =>
        usage(SysmlSymbolKind.PortUsage, u.commonUsageElements, occurrenceDirection(u.occurrenceUsagePrefix), owner,
          ownerName, reporter)
      case u: SysmlAst.ConnectionUsage =>
        usage(SysmlSymbolKind.ConnectionUsage, u.commonUsageElements, occurrenceDirection(u.occurrenceUsagePrefix),
          owner, ownerName, reporter)
      case u: SysmlAst.AllocationUsage =>
        usage(SysmlSymbolKind.AllocationUsage, u.commonUsageElements, occurrenceDirection(u.occurrenceUsagePrefix),
          owner, ownerName, reporter)
      case u: SysmlAst.ItemUsage =>
        usage(SysmlSymbolKind.ItemUsage, u.commonUsageElements, occurrenceDirection(u.occurrenceUsagePrefix), owner,
          ownerName, reporter)
      case u: SysmlAst.AttributeUsage =>
        usage(SysmlSymbolKind.AttributeUsage, u.commonUsageElements,
          SysmlIndex.directionText(u.prefix.refPrefix.direction), owner, ownerName, reporter)
      case u: SysmlAst.ReferenceUsage =>
        usage(SysmlSymbolKind.ReferenceUsage, u.commonUsageElements, SysmlIndex.directionText(u.prefix.direction),
          owner, ownerName, reporter)
      case g: SysmlAst.GumboAnnotation =>
        annex(g, owner, ownerName, reporter)
      case i: SysmlAst.Import =>
        // (not indexed; its annotations belong to the declaration holding it)
        other(e)
        for (a <- i.annotations) {
          node(a, owner, ownerName, reporter)
        }
      case a: SysmlAst.AliasMember =>
        other(e)
        for (an <- a.annotations) {
          node(an, owner, ownerName, reporter)
        }
      case _ =>
        other(e)
    }
  }

  /** a node met but not indexed */
  def other(e: SysmlAst.AttrNode): Unit = {
    nodes = nodes + 1
    others = others + 1
    if (e.posOpt.isEmpty) {
      nodesWithoutPosition = nodesWithoutPosition + 1
    }
  }

  /** a GUMBO annex: its delimiters found around the front end's subclause or library position (which excludes them),
    * its body re-read by the GUMBO parser in the SysML dialect */
  def annex(g: SysmlAst.GumboAnnotation, owner: Z, ownerName: String, reporter: Reporter): Unit = {
    nodes = nodes + 1
    val (isLibrary, posOpt): (B, Option[Position]) = g.gumboNode match {
      case l: GclLib => (T, l.posOpt)
      case s: GclSubclause => (F, s.posOpt)
      case n => (F, n.posOpt)
    }
    posOpt match {
      case Some(p) =>
        val kc = tokens.firstAtOrAfter(p.offset)
        var open = kc - 1
        while (open >= 0 && tokens.kinds(open) != SysmlTokenKind.AnnexOpen) {
          open = open - 1
        }
        var close = kc
        while (close < tokens.size && tokens.kinds(close) != SysmlTokenKind.AnnexClose) {
          close = close + 1
        }
        if (open < 0 || close >= tokens.size) {
          anomalies.append((p.offset, "no '/*{' … '}*/' around the GUMBO annex"))
          return
        }
        val hasLanguage = open >= 2 && tokens.kinds(open - 1) == SysmlTokenKind.Str &&
          source.text(tokens.span(open - 2)) == "language"
        val first: Z = if (hasLanguage) open - 2 else open
        if (!hasLanguage) {
          anomalies.append((tokens.starts(open), "no 'language \"GUMBO\"' before '/*{'"))
        }
        val span = Span(tokens.starts(first), tokens.ends(close) - tokens.starts(first))
        val body = Span(tokens.ends(open), tokens.starts(close) - tokens.ends(open))
        val id = symbols.size
        val nameSpanOpt: Option[Span] = if (hasLanguage) Some(tokens.span(open - 1)) else None()
        val qn: String = if (ownerName == "") "GUMBO" else st"$ownerName::GUMBO".render
        symbols.append(SysmlSymbol(id = id,
          kind = if (isLibrary) SysmlSymbolKind.GumboLibrary else SysmlSymbolKind.GumboSubclause, name = "GUMBO",
          qualifiedName = qn, nameSpanOpt = nameSpanOpt, span = span, bodySpanOpt = Some(body), owner = owner,
          direction = "", typeName = "", uncertain = !hasLanguage))
        val a = GumboSyntax.parse(source = source, body = body, dialect = GumboDialect.Sysml, isLibrary = isLibrary,
          uncertain = F, reporter = reporter)
        gumboErrors = gumboErrors + a.lexErrors + a.parseErrors
        gumbo.append((id, a))
      case _ =>
        nodesWithoutPosition = nodesWithoutPosition + 1
    }
  }
}
