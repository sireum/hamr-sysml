// #Sireum
package org.sireum.hamr.sysml.kerml.xpect

import org.sireum._
import org.sireum.message.{Position, Reporter}

/** Reads the Xpect test files of the OMG SysML v2 pilot implementation (`*.kerml.xt`, `*.sysml.xt`): their
  * setup and their XPECT statements, as the Xpect framework (0.3) interprets them. It does not run them:
  * a test runner gets the actual results (issues, scopes, link targets) from a front end, and compares them
  * with [[Xpect.matches]], [[Xpect.matchesText]] and [[Xpect.Test.issuesOnLine]].
  *
  * How Xpect interprets a file, as followed here:
  *  - A statement is `XPECT [!] [FIXME] method [at OFFSET] ( --> expectation | SEP <lines> SEP )`, where
  *    SEP is a run of three or more equal characters ending the line, usually `---`. It is normally in a
  *    comment of the test's language: a line note, a block note or a block comment.
  *  - The statement's target is the first match of OFFSET after the statement (`|` in OFFSET marks the
  *    exact position within the match), or else the first token after the statement.
  *  - Its next line is the line of the first token after the statement. Issues are mapped to lines: an
  *    issue whose range overlaps a statement's next line, with a severity that statement consumes.
  *  - An issue that no statement consumes makes the whole file fail.
  *  - Expectations are split into items (lines, or comma-separated values). Items are compared without
  *    whitespace; `!x` means x must not occur and `...` allows other values.
  *
  * Offsets count UTF-16 code units, as Java strings and Xtext do, so they can be compared with the pilot's.
  *
  * Known differences from Xpect, none of which the pilot's tests use: comments between the words of an
  * XPECT statement are not allowed; an actual value containing a comment delimiter is not escaped
  * before it is compared; `linkedFragment`, `linkedFragments` and setup components other than the
  * resource set (such as ignored issues) are reported as unsupported.
  */
object Xpect {

  @enum object Severity {
    "Error"
    "Warning"
    "Info"
  }

  /** How a method's expectation is split into items. */
  @enum object Shape {
    // noErrors, noWarnings, noIssues: any text after the method is not compared
    "NoExpectation"
    // errors, warnings, infos, issues, exportedObjects: one item per line
    "Lines"
    // scope: comma-separated values
    "Values"
    // linkedName: the whole text
    "Text"
  }

  /** A range of a test file, in UTF-16 code units. */
  @datatype class Region(val offset: Z, val length: Z) {
    @strictpure def end: Z = offset + length

    /** Whether the range offset until offset + length overlaps this region, as Xpect matches issues to lines. */
    @strictpure def overlaps(issueOffset: Z, issueLength: Z): B = issueOffset < end && issueOffset + issueLength > offset
  }

  /** One expected value: `!x` is negated (x must not occur), and `...` is a wildcard (other values may occur). */
  @datatype class Item(val text: String, val negated: B, val wildcard: B) {
    @strictpure def isPure: B = !negated && !wildcard

    @strictpure def normalized: String = normalize(text)
  }

  /** An issue that a front end reports in a test file: its severity, range, and text as Xpect formats it,
    * `"message" at "text of the range"`. */
  @datatype class Issue(val severity: Severity.Type, val offset: Z, val length: Z, val text: String)

  /** An XPECT statement.
    *
    * @param method      the method name as written, e.g. `errors` or `scope`
    * @param ignore      `XPECT!`: Xpect does not run the statement, but it still consumes issues
    * @param fixme       `XPECT FIXME`: the statement is expected to fail, and fails if it passes
    * @param region      from `XPECT` to the end of the expectation (Xpect's "extended region")
    * @param at          the OFFSET argument after `at`, as written but without quotes
    * @param target      the offset the statement applies to (see [[Xpect]]), or -1 if there is none
    * @param nextLine    the line of the first token after the statement, without its line break
    * @param expectation the expectation text, with a multi-line expectation's indentation removed
    * @param items       the expectation split per the method's [[Shape]]
    */
  @datatype class Statement(val method: String,
                            val ignore: B,
                            val fixme: B,
                            val region: Region,
                            val at: Option[String],
                            val target: Z,
                            val nextLine: Region,
                            val expectation: Option[String],
                            val items: ISZ[Item]) {
    @strictpure def shape: Shape.Type = Xpect.shape(method)

    @strictpure def consumes: ISZ[Severity.Type] = Xpect.consumes(method)
  }

  /** A resource of the setup: the test file itself, or a file loaded from `from` (else from `name`), with
    * `name` as its resource name when given. Paths starting with `/` are relative to the test project,
    * others to the test file's folder. */
  @datatype class SetupFile(val isThisFile: B, val name: Option[String], val from: Option[String]) {
    @strictpure def source: Option[String] = if (from.nonEmpty) from else name
  }

  /** A test file: the suite (the Java test class), whether `XPECT_IGNORE` makes Xpect skip it, the
    * resources to load, and the statements in file order. */
  @datatype class Test(val suite: String, val ignore: B, val resourceSet: ISZ[SetupFile], val statements: ISZ[Statement]) {

    /** Whether some statement consumes an issue with severity at offset with length (see [[Xpect]]). */
    @pure def consumes(severity: Severity.Type, offset: Z, length: Z): B = {
      for (s <- statements if ops.ISZOps(s.consumes).contains(severity) && s.nextLine.overlaps(offset, length)) {
        return T
      }
      return F
    }

    /** The issues Xpect maps to line: those overlapping it with a severity that some statement whose next
      * line is line consumes. A `noErrors`-style statement fails if there is any, whatever its severity;
      * an `errors`-style statement compares those with its own severities. */
    @pure def issuesOnLine(line: Region, issues: ISZ[Issue]): ISZ[Issue] = {
      var severities = ISZ[Severity.Type]()
      for (s <- statements if s.nextLine == line; v <- s.consumes if !ops.ISZOps(severities).contains(v)) {
        severities = severities :+ v
      }
      return for (i <- issues if ops.ISZOps(severities).contains(i.severity) && line.overlaps(i.offset, i.length)) yield i
    }
  }

  @strictpure def shape(method: String): Shape.Type =
    if (method == "errors" || method == "warnings" || method == "infos" || method == "issues" ||
      method == "exportedObjects") Shape.Lines
    else if (method == "scope") Shape.Values
    else if (method == "linkedName") Shape.Text
    else Shape.NoExpectation

  /** The severities of the issues a method consumes (Xpect's `@ConsumedIssues`). */
  @strictpure def consumes(method: String): ISZ[Severity.Type] =
    if (method == "errors" || method == "noErrors" || method == "noerrors") ISZ(Severity.Error)
    else if (method == "warnings" || method == "noWarnings" || method == "nowarnings") ISZ(Severity.Warning)
    else if (method == "infos") ISZ(Severity.Info)
    else if (method == "issues" || method == "noIssues") ISZ(Severity.Error, Severity.Warning, Severity.Info)
    else ISZ()

  /** Whether a method takes `('at' OFFSET)?` (Xpect's `@ParameterParser`). */
  @strictpure def hasOffset(method: String): B = method == "scope" || method == "linkedName"

  /** The methods supported: Xpect's validation tests, and the scoping, linking and indexing tests the
    * pilot's tests use. */
  @strictpure def isKnownMethod(method: String): B =
    shape(method) != Shape.NoExpectation || consumes(method).nonEmpty

  /** Java's Character.isWhitespace, used by Xpect for expectation regions, items and indentation. */
  @strictpure def isJavaWhitespace(c: C): B =
    c == ' ' || ('\t' <= c && c <= '\r') || ('\u001C' <= c && c <= '\u001F') || c == '\u1680' ||
      ('\u2000' <= c && c <= '\u2006') || ('\u2008' <= c && c <= '\u200A') || c == '\u2028' || c == '\u2029' ||
      c == '\u205F' || c == '\u3000'

  /** `\s` of Java regular expressions, used by Xpect to normalize items and to parse parameters. */
  @strictpure def isRegexSpace(c: C): B = c == ' ' || ('\t' <= c && c <= '\r')

  /** The WS terminal of the KerML, SysML and Xpect grammars. */
  @strictpure def isLexSpace(c: C): B = c == ' ' || c == '\t' || c == '\r' || c == '\n'

  @strictpure def isIdStart(c: C): B = ('a' <= c && c <= 'z') || ('A' <= c && c <= 'Z') || c == '_'

  @strictpure def isIdPart(c: C): B = isIdStart(c) || ('0' <= c && c <= '9')

  /** The UTF-16 code units of s, each as a C: a character outside the Basic Multilingual Plane becomes
    * its two surrogates. conversions.String.fromCis turns such a sequence back into s. */
  @pure def utf16(s: String): ISZ[C] = {
    val cis = conversions.String.toCis(s)
    var n: Z = 0
    for (c <- cis) {
      n = n + (if (c.toZ > 0xFFFF) 2 else 1)
    }
    if (n == cis.size) {
      return cis
    }
    val r = MSZ.create(n, ' ')
    var i: Z = 0
    for (c <- cis) {
      val z = c.toZ
      if (z > 0xFFFF) {
        val v = z - 0x10000
        r(i) = conversions.U32.toC(conversions.Z.toU32(0xD800 + v / 0x400))
        r(i + 1) = conversions.U32.toC(conversions.Z.toU32(0xDC00 + v % 0x400))
        i = i + 2
      } else {
        r(i) = c
        i = i + 1
      }
    }
    return r.toIS
  }

  /** An item without whitespace, as Xpect compares items (case-sensitive, whitespace-insensitive). */
  @pure def normalize(s: String): String = {
    val cis = conversions.String.toCis(s)
    var n: Z = 0
    for (c <- cis if !isRegexSpace(c)) {
      n = n + 1
    }
    if (n == cis.size) {
      return s
    }
    val r = MSZ.create(n, ' ')
    var i: Z = 0
    for (c <- cis if !isRegexSpace(c)) {
      r(i) = c
      i = i + 1
    }
    return conversions.String.fromCms(r)
  }

  /** Whether actual values match expected items, as Xpect's unordered comparison does: without negated
    * items or wildcards, the two must be equal as multisets; otherwise every plain item must occur in
    * actual and no negated item may occur. */
  @pure def matches(expected: ISZ[Item], actual: ISZ[String]): B = {
    var counts = HashMap.empty[String, Z]
    for (a <- actual) {
      val n = normalize(a)
      counts = counts + n ~> (counts.get(n).getOrElse(0) + 1)
    }
    if (ops.ISZOps(expected).forall((i: Item) => i.isPure)) {
      if (expected.size != actual.size) {
        return F
      }
      for (i <- expected) {
        val n = i.normalized
        val k = counts.get(n).getOrElse(0)
        if (k == 0) {
          return F
        }
        counts = counts + n ~> (k - 1)
      }
      return T
    }
    for (i <- expected if !i.wildcard) {
      val found = counts.get(i.normalized).getOrElse(0) > 0
      if (i.negated == found) {
        return F
      }
    }
    return T
  }

  /** Whether an actual string matches a [[Shape.Text]] expectation, ignoring whitespace. Xpect does not
    * accept an empty actual value. */
  @pure def matchesText(expectation: String, actual: String): B = {
    return actual.size > 0 && normalize(expectation) == normalize(actual)
  }

  /** The values a scope expectation compares with. When it has a wildcard, Xpect compares only the listed
    * names that resolve in the scope (`inScope`); otherwise all the names in the scope (`all`). */
  @pure def scopeActual(expected: ISZ[Item], all: ISZ[String], inScope: String => B @pure): ISZ[String] = {
    if (ops.ISZOps(expected).exists((i: Item) => i.wildcard)) {
      return for (i <- expected if !i.wildcard && inScope(i.text)) yield i.text
    }
    return all
  }

  /** Splits an expectation into items, as Xpect's `ExpectationCollection.init` does when items are not
    * quoted: separator splits items, whitespace around an item is dropped, `!` starts a negated item, `\`
    * escapes the next character, and an item `...` is a wildcard unless it is the first one. */
  @pure def items(expectation: String, separator: C): ISZ[Item] = {
    var r = ISZ[Item]()
    var esc = F
    var escaped = T
    var neg = F
    var item = ISZ[C]()
    var ws = ISZ[C]()

    def add(): Unit = {
      val text = conversions.String.fromCis(item)
      r = r :+ Item(text = text, negated = neg, wildcard = !escaped && !neg && text == "...")
      return
    }

    for (c0 <- conversions.String.toCis(expectation)) {
      var c = c0
      var skip = F
      if (!esc) {
        if (c == separator) {
          if (item.nonEmpty) {
            add()
          }
          neg = F
          escaped = F
          item = ISZ()
          ws = ISZ()
          skip = T
        } else if (isJavaWhitespace(c)) {
          ws = ws :+ c
          skip = T
        } else if (c == '!' && item.isEmpty) {
          neg = T
          skip = T
        } else if (c == '\\') {
          escaped = T
          esc = T
          skip = T
        }
      } else {
        esc = F
        if (c == 'n') {
          c = '\n'
        } else if (c == 'r') {
          c = '\r'
        }
      }
      if (!skip) {
        if (ws.nonEmpty) {
          if (item.nonEmpty) {
            item = item ++ ws
          }
          ws = ISZ()
        }
        item = item :+ c
      }
    }
    if (item.nonEmpty) {
      add()
    }
    return r
  }

  /** A token of the test's language, enough to tell hidden tokens (whitespace and notes) from others. */
  @datatype class Token(val offset: Z, val length: Z, val hidden: B)

  /** The test file's text as UTF-16 code units (see [[utf16]]), with the line and token operations Xpect
    * uses. */
  @datatype class Text(val cis: ISZ[C]) {

    @strictpure def size: Z = cis.size

    @pure def substring(start: Z, until: Z): String = {
      return ops.StringOps.substring(cis, start, until)
    }

    /** Java's String.indexOf(c, from). */
    @pure def indexOf(c: C, from: Z): Z = {
      var i: Z = if (from < 0) 0 else from
      while (i < cis.size) {
        if (cis(i) == c) {
          return i
        }
        i = i + 1
      }
      return -1
    }

    /** Java's String.lastIndexOf(c, from). */
    @pure def lastIndexOf(c: C, from: Z): Z = {
      var i: Z = if (from >= cis.size) cis.size - 1 else from
      while (i >= 0) {
        if (cis(i) == c) {
          return i
        }
        i = i - 1
      }
      return -1
    }

    /** Java's String.indexOf(s, from). */
    @pure def indexOfString(s: String, from: Z): Z = {
      val other = utf16(s)
      var i: Z = if (from < 0) 0 else from
      while (i + other.size <= cis.size) {
        var j = 0
        while (j < other.size && cis(i + j) == other(j)) {
          j = j + 1
        }
        if (j == other.size) {
          return i
        }
        i = i + 1
      }
      return -1
    }

    @pure def currentLineEnd(offset: Z): Z = {
      val nl = indexOf('\n', offset)
      if (nl > 0) {
        return if (cis(nl - 1) == '\r') nl - 1 else nl
      }
      return cis.size
    }

    @pure def currentLineStart(offset: Z): Z = {
      return lastIndexOf('\n', offset) + 1
    }

    @pure def nextLineStart(offset: Z): Z = {
      return indexOf('\n', offset) + 1
    }

    @pure def previousLineEnd(offset: Z): Z = {
      val nl = lastIndexOf('\n', offset)
      if (nl > 0) {
        return if (cis(nl - 1) == '\r') nl - 1 else nl
      }
      return nl
    }

    @pure def startsWith(offset: Z, s: String): B = {
      val other = utf16(s)
      if (offset < 0 || offset + other.size > cis.size) {
        return F
      }
      for (j <- 0 until other.size) {
        if (cis(offset + j) != other(j)) {
          return F
        }
      }
      return T
    }

    /** The tokens of the file: whitespace, line notes and block notes are hidden; block comments, strings
      * and names are single tokens; any other character is a token by itself, except that a run of
      * identifier characters is one token. An unterminated block note or comment is a lexical error that
      * takes the rest of the file, as in the pilot's lexer, so no token follows it. */
    @pure def tokens: ISZ[Token] = {
      val n = cis.size
      val r = MSZ.create(n, Token(offset = 0, length = 0, hidden = F))
      var count: Z = 0
      var i: Z = 0

      def closeComment(start: Z): Z = {
        val e = indexOfString("*/", start)
        return if (e < 0) n else e + 2
      }

      def quoted(start: Z, q: C): Z = {
        var j = start + 1
        while (j < n && cis(j) != q) {
          if (cis(j) == '\\') {
            j = j + 1
          }
          j = j + 1
        }
        return if (j < n) j + 1 else n
      }

      while (i < n) {
        val c = cis(i)
        var end = i + 1
        var hidden = F
        if (isLexSpace(c)) {
          while (end < n && isLexSpace(cis(end))) {
            end = end + 1
          }
          hidden = T
        } else if (startsWith(i, "//*") || startsWith(i, "/*")) {
          val bodyStart: Z = if (cis(i + 1) == '/') i + 3 else i + 2
          end = closeComment(bodyStart)
          hidden = cis(i + 1) == '/' || indexOfString("*/", bodyStart) < 0
        } else if (startsWith(i, "//")) {
          val nl = indexOf('\n', i)
          end = if (nl < 0) n else nl + 1
          hidden = T
        } else if (c == '"' || c == '\'') {
          end = quoted(i, c)
        } else if (isIdPart(c)) {
          while (end < n && isIdPart(cis(end))) {
            end = end + 1
          }
        }
        r(count) = Token(offset = i, length = end - i, hidden = hidden)
        count = count + 1
        i = end
      }
      val all: ISZ[Token] = r.toIS
      return ops.ISZOps(all).slice(0, count)
    }
  }

  /** The index of the token containing offset, or tokens.size if there is none. */
  @pure def tokenAt(tokens: ISZ[Token], offset: Z): Z = {
    var lo: Z = 0
    var hi: Z = tokens.size - 1
    while (lo <= hi) {
      val mid = (lo + hi) / 2
      val t = tokens(mid)
      if (offset < t.offset) {
        hi = mid - 1
      } else if (offset >= t.offset + t.length) {
        lo = mid + 1
      } else {
        return mid
      }
    }
    return tokens.size
  }

  /** The first non-hidden token after token k, or tokens.size. */
  @pure def nextNonHidden(tokens: ISZ[Token], k: Z): Z = {
    var i = k + 1
    while (i < tokens.size && tokens(i).hidden) {
      i = i + 1
    }
    return i
  }

  /** A statement as found, before its target and next line are known. */
  @datatype class Found(val method: String,
                        val ignore: B,
                        val fixme: B,
                        val node: Region,
                        val region: Region,
                        val at: Option[String],
                        val expectation: Option[String])

  /** Reads a test file. Problems that make Xpect reject a file or a statement (a missing setup, an OFFSET
    * not found, no line after a statement, an unknown method) are reported as errors at their position,
    * with uri; positions count UTF-16 code units. */
  @pure def read(uri: String, content: String, reporter: Reporter): Option[Test] = {
    val text = Text(utf16(content))

    @strictpure def pos(offset: Z, length: Z): Option[Position] =
      position(text = text, uri = uri, offset = offset, length = length)

    // the setup
    val setupStart = text.indexOfString("XPECT_SETUP", 0)
    if (setupStart < 0) {
      reporter.error(None(), kind, s"$uri: no XPECT_SETUP")
      return None()
    }
    val setupEnd = text.indexOfString("END_SETUP", setupStart)
    if (setupEnd < 0) {
      reporter.error(pos(setupStart, 11), kind, "XPECT_SETUP without END_SETUP")
      return None()
    }
    val setup = readSetup(text, setupStart + 11, setupEnd)
    setup match {
      case Either.Right((offset, msg)) =>
        reporter.error(pos(offset, 1), kind, msg)
        return None()
      case _ =>
    }
    val (suite, resourceSet): (String, ISZ[SetupFile]) = setup.left

    def isWordAt(start: Z, length: Z): B = {
      return (start == 0 || !isIdPart(text.cis(start - 1))) &&
        (start + length >= text.size || !isIdPart(text.cis(start + length)))
    }

    def skipSpace(k: Z): Z = {
      var m = k
      while (m < text.size && isLexSpace(text.cis(m))) {
        m = m + 1
      }
      return m
    }

    // XPECT_IGNORE: Xpect skips the whole file
    var ignoreFile = F
    var g = text.indexOfString("XPECT_IGNORE", 0)
    while (g >= 0 && !ignoreFile) {
      ignoreFile = isWordAt(g, 12) && !(g >= setupStart && g < setupEnd)
      g = text.indexOfString("XPECT_IGNORE", g + 12)
    }

    // the statements, without their targets
    var found = ISZ[Found]()
    var i = text.indexOfString("XPECT", 0)
    while (i >= 0) {
      val start = i
      if (isWordAt(start, 5) && !(start >= setupStart && start < setupEnd)) {
        var j = skipSpace(start + 5)
        var ignore = F
        if (j < text.size && text.cis(j) == '!') {
          ignore = T
          j = skipSpace(j + 1)
        }
        var fixme = F
        if (text.startsWith(j, "FIXME") && isWordAt(j, 5)) {
          fixme = T
          j = skipSpace(j + 5)
        }
        if (j < text.size && text.cis(j) == '^') {
          j = j + 1
        }
        val mStart = j
        while (j < text.size && isIdPart(text.cis(j))) {
          j = j + 1
        }
        if (j == mStart) {
          reporter.error(pos(start, 5), kind, "XPECT without a method")
        } else {
          val method = text.substring(mStart, j)
          if (!isKnownMethod(method)) {
            reporter.error(pos(mStart, j - mStart), kind, s"Unknown or unsupported XPECT method '$method'")
          }
          found = found :+ statement(text = text, uri = uri, method = method, ignore = ignore, fixme = fixme,
            node = Region(start, j - start), reporter = reporter)
        }
      }
      i = text.indexOfString("XPECT", start + 5)
    }

    // targets and next lines need every statement's region
    val tokens = text.tokens

    def invocationAt(offset: Z): B = {
      if (offset < 0) {
        return F
      }
      for (f <- found if f.region.offset <= offset && offset <= f.region.end) {
        return T
      }
      return F
    }

    var statements = ISZ[Statement]()
    for (f <- found) {
      val k = tokenAt(tokens, f.region.end)
      val next = nextNonHidden(tokens, k)
      val nextLine: Region =
        if (next < tokens.size) {
          val o = tokens(next).offset
          val s = text.currentLineStart(o)
          Region(s, text.currentLineEnd(o) - s)
        } else {
          Region(-1, 0)
        }
      if (next >= tokens.size && consumes(f.method).nonEmpty) {
        reporter.error(pos(f.node.offset, f.node.length), kind, "No line with non-hidden tokens after the statement")
      }
      var target: Z = -1
      f.at match {
        case Some(at0) =>
          val bar = ops.StringOps(at0).indexOf('|')
          val (at, add): (String, Z) =
            if (bar >= 0) (st"${ops.StringOps(at0).substring(0, bar)}${ops.StringOps(at0).substring(bar + 1, at0.size)}".render, bar)
            else (at0, 0)
          var from = f.region.end
          var result: Z = -1
          var searching = T
          while (searching) {
            result = text.indexOfString(at, from)
            from = result + 1
            searching = invocationAt(result)
          }
          if (result < 0) {
            reporter.error(pos(f.node.offset, f.node.length), kind, s"OFFSET '$at' not found")
          } else {
            target = result + add
          }
        case _ =>
          if (k < tokens.size && !tokens(k).hidden) {
            target = tokens(k).offset
          } else if (next < tokens.size) {
            target = tokens(next).offset
          } else if (hasOffset(f.method)) {
            reporter.error(pos(f.node.offset, f.node.length), kind, "End of file reached while looking for the OFFSET")
          }
      }
      val items: ISZ[Item] = f.expectation match {
        case Some(e) =>
          shape(f.method) match {
            case Shape.Lines => Xpect.items(e, '\n')
            case Shape.Values => Xpect.items(e, ',')
            case Shape.Text => ISZ(Item(text = e, negated = F, wildcard = F))
            case Shape.NoExpectation => ISZ()
          }
        case _ => ISZ()
      }
      statements = statements :+ Statement(method = f.method, ignore = f.ignore, fixme = f.fixme, region = f.region,
        at = f.at, target = target, nextLine = nextLine, expectation = f.expectation, items = items)
    }

    return Some(Test(suite = suite, ignore = ignoreFile, resourceSet = resourceSet, statements = statements))
  }

  val kind: String = "Xpect"

  /** The position of offset until offset + length in a test file; lines and columns count from 1, and
    * columns and offsets count UTF-16 code units. */
  @pure def position(text: Text, uri: String, offset: Z, length: Z): Option[Position] = {
    var line: Z = 1
    for (i <- 0 until (if (offset < text.size) offset else text.size) if text.cis(i) == '\n') {
      line = line + 1
    }
    val column = offset - (text.lastIndexOf('\n', offset - 1) + 1) + 1
    return Some(message.FlatPos(uriOpt = Some(uri), beginLine32 = conversions.Z.toU32(line),
      beginColumn32 = conversions.Z.toU32(column), endLine32 = conversions.Z.toU32(line),
      endColumn32 = conversions.Z.toU32(column + length), offset32 = conversions.Z.toU32(offset),
      length32 = conversions.Z.toU32(length)))
  }

  /** Finds a statement's parameter and expectation, as Xpect's ParameterRegionProvider,
    * ExpectationRegionProvider and ParameterParserImpl do. */
  @pure def statement(text: Text,
                      uri: String,
                      method: String,
                      ignore: B,
                      fixme: B,
                      node: Region,
                      reporter: Reporter): Found = {
    val paramStart = node.end
    val paramEnd = text.currentLineEnd(paramStart)

    // the expectation: --> on the statement's line, or between two separators
    var expectationRegion: Option[Region] = None()
    var separatorOffset: Z = paramEnd
    var indentation: String = ""
    var multiLine = F
    val sl = text.indexOfString("-->", paramStart)
    if (sl >= 0 && sl < paramEnd) {
      var tokenStart = sl + 3
      if (tokenStart < paramEnd && isJavaWhitespace(text.cis(tokenStart))) {
        tokenStart = tokenStart + 1
      }
      expectationRegion = Some(Region(tokenStart, paramEnd - tokenStart))
      separatorOffset = sl
    } else {
      var openingEnd = paramEnd
      while (openingEnd > 0 && openingEnd < text.size && isJavaWhitespace(text.cis(openingEnd))) {
        openingEnd = openingEnd - 1
      }
      if (openingEnd < text.size) {
        val sepChar = text.cis(openingEnd)
        var sepLength: Z = 1
        var k = openingEnd - 1
        while (k >= 0 && text.cis(k) == sepChar) {
          sepLength = sepLength + 1
          k = k - 1
        }
        if (sepLength > 2) {
          val separator = conversions.String.fromCis(ISZ.create(sepLength, sepChar))
          val closing = text.indexOfString(separator, paramEnd)
          if (closing >= 0) {
            val prefix = text.substring(text.currentLineStart(node.offset), node.offset)
            val start = text.nextLineStart(paramStart)
            val end = text.previousLineEnd(closing)
            indentation = findIndentation(text = text, prefix0 = prefix, offset = start, end = end)
            expectationRegion = Some(Region(start, end - start))
            separatorOffset = openingEnd + 1 - sepLength
            multiLine = T
          }
        }
      }
    }

    // the parameter: from the method to the expectation's separator or the end of the line. Xpect ignores
    // the parameter text of methods without parameters, such as the "-" of "errors --->".
    val pEnd: Z = if (separatorOffset < paramEnd) separatorOffset else paramEnd
    var at: Option[String] = None()
    if (hasOffset(method)) {
      val param = utf16(text.substring(paramStart, pEnd))
      var p: Z = 0
      while (p < param.size && isRegexSpace(param(p))) {
        p = p + 1
      }
      if (p < param.size) {
        if (p + 2 <= param.size && param(p) == 'a' && param(p + 1) == 't') {
          // 'at' OFFSET, where OFFSET is '...' or a run of non-space characters
          p = p + 2
          while (p < param.size && isRegexSpace(param(p))) {
            p = p + 1
          }
          var e = p
          if (p < param.size && param(p) == '\'') {
            e = p + 1
            while (e < param.size && param(e) != '\'') {
              e = e + 1
            }
            at = Some(ops.StringOps.substring(param, p + 1, e))
            e = e + 1
          } else {
            while (e < param.size && !isRegexSpace(param(e))) {
              e = e + 1
            }
            at = Some(ops.StringOps.substring(param, p, e))
          }
          while (e < param.size && isRegexSpace(param(e))) {
            e = e + 1
          }
          if (e < param.size || at == Some("")) {
            reporter.error(position(text = text, uri = uri, offset = paramStart, length = pEnd - paramStart), kind,
              s"Invalid parameter of XPECT $method; expected: ('at' OFFSET)?")
          }
        } else {
          reporter.error(position(text = text, uri = uri, offset = paramStart, length = pEnd - paramStart), kind,
            s"Invalid parameter of XPECT $method; expected: ('at' OFFSET)?")
        }
      }
    }

    val (regionEnd, expectation): (Z, Option[String]) = expectationRegion match {
      case Some(r) =>
        val raw: String = if (r.length < 0) "" else text.substring(r.offset, r.end)
        if (multiLine) {
          val lines = splitIntoLines(raw)
          val stripped: ISZ[String] = for (l <- lines) yield
            if (ops.StringOps(l).startsWith(indentation)) ops.StringOps(l).substring(indentation.size, l.size) else l
          (if (r.end > pEnd) r.end else pEnd, Some(st"${(stripped, "\n")}".render))
        } else {
          (r.end, Some(raw))
        }
      case _ => (pEnd, None())
    }
    return Found(method = method, ignore = ignore, fixme = fixme, node = node,
      region = Region(node.offset, regionEnd - node.offset), at = at, expectation = expectation)
  }

  /** Xpect's Text.splitIntoLines: split at \n, dropping a \r before it, keeping a last empty line. */
  @pure def splitIntoLines(s: String): ISZ[String] = {
    val cis = conversions.String.toCis(s)
    var r = ISZ[String]()
    var last: Z = 0
    for (i <- 0 until cis.size if cis(i) == '\n') {
      val end: Z = if (i > 0 && cis(i - 1) == '\r') i - 1 else i
      r = r :+ ops.StringOps.substring(cis, last, end)
      last = i + 1
    }
    r = r :+ ops.StringOps.substring(cis, last, cis.size)
    return r
  }

  /** Xpect's Text.findIndentation(prefix, offset, end): the indentation common to the expectation's
    * lines, preferring the comment prefix of the statement's line when most lines start with it. */
  @pure def findIndentation(text: Text, prefix0: String, offset: Z, end: Z): String = {
    if (end <= offset) {
      return ""
    }
    // Java's trimRight with Character.isWhitespace
    val pcis = conversions.String.toCis(prefix0)
    var pe = pcis.size
    while (pe > 0 && isJavaWhitespace(pcis(pe - 1))) {
      pe = pe - 1
    }
    val prefix = ops.StringOps.substring(pcis, 0, pe)
    var prefixed = ISZ[String]()
    var unprefixed = ISZ[String]()
    for (line <- splitIntoLines(text.substring(offset, end))) {
      if (ops.StringOps(line).startsWith(prefix)) {
        prefixed = prefixed :+ ops.StringOps(line).substring(prefix.size, line.size)
      } else {
        unprefixed = unprefixed :+ line
      }
    }
    if (prefix.size == 0 && unprefixed.isEmpty) {
      return ""
    }
    val usePrefixed = prefixed.size > unprefixed.size
    val lines: ISZ[ISZ[C]] = for (l <- if (usePrefixed) prefixed else unprefixed) yield conversions.String.toCis(l)
    var result = conversions.String.toCis(if (usePrefixed) prefix else "")
    var i: Z = 0
    while (T) {
      val first = lines(0)
      if (i >= first.size) {
        return conversions.String.fromCis(result)
      }
      val c = first(i)
      if (!isJavaWhitespace(c) || c == '\n') {
        return conversions.String.fromCis(result)
      }
      for (j <- 1 until lines.size) {
        val l = lines(j)
        if (i >= l.size || c != l(i)) {
          return conversions.String.fromCis(result)
        }
      }
      result = result :+ c
      i = i + 1
    }
    return conversions.String.fromCis(result)
  }

  /** A token of XPECT_SETUP: kind 'i' (dotted identifier), 's' (string), or '{', '}', '='. */
  @datatype class SetupTok(val offset: Z, val kind: C, val text: String)

  /** A setup component `Name literal* { assignment* }`, or an assignment `key = "value"` / `key = Component`. */
  @datatype class SetupNode(val offset: Z, val name: String, val literals: ISZ[String], val children: ISZ[SetupNode],
                            val key: Option[String], val value: Option[String])

  /** Parses the components of XPECT_SETUP (Xpect's grammar rules Assignment and Component). */
  @record class SetupParser(val toks: ISZ[SetupTok], val end: Z, var k: Z, var error: Option[(Z, String)]) {

    /** Assignment* up to '}' or the end. */
    def assignments(): ISZ[SetupNode] = {
      var r = ISZ[SetupNode]()
      while (error.isEmpty && k < toks.size && toks(k).kind != '}') {
        val t = toks(k)
        if (t.kind == 'i' && k + 1 < toks.size && toks(k + 1).kind == '=') {
          k = k + 2
          if (k < toks.size && toks(k).kind == 's') {
            r = r :+ SetupNode(offset = t.offset, name = "", literals = ISZ(), children = ISZ(), key = Some(t.text),
              value = Some(toks(k).text))
            k = k + 1
          } else {
            val n = component()
            r = r :+ n(key = Some(t.text))
          }
        } else if (t.kind == 'i' || t.kind == '{') {
          r = r :+ component()
        } else {
          error = Some((t.offset, "Unexpected token in XPECT_SETUP"))
        }
      }
      return r
    }

    /** Name? literal* { Assignment* } */
    def component(): SetupNode = {
      val offset: Z = if (k < toks.size) toks(k).offset else end
      var name: String = ""
      if (k < toks.size && toks(k).kind == 'i') {
        name = toks(k).text
        k = k + 1
      }
      var literals = ISZ[String]()
      while (k < toks.size && toks(k).kind == 's') {
        literals = literals :+ toks(k).text
        k = k + 1
      }
      var children = ISZ[SetupNode]()
      if (k < toks.size && toks(k).kind == '{') {
        k = k + 1
        children = assignments()
        if (k < toks.size && toks(k).kind == '}') {
          k = k + 1
        } else if (error.isEmpty) {
          error = Some((if (k < toks.size) toks(k).offset else end, "Missing '}' in XPECT_SETUP"))
        }
      }
      return SetupNode(offset = offset, name = name, literals = literals, children = children, key = None(), value = None())
    }
  }

  /** A resource of the setup (`ThisFile` or `File`), or an error. */
  @pure def setupFile(n: SetupNode): Either[SetupFile, (Z, String)] = {
    val name: Option[String] = if (n.literals.nonEmpty) Some(n.literals(0)) else None()
    var from: Option[String] = None()
    for (c <- n.children) {
      if (c.key == Some("from") && c.value.nonEmpty) {
        from = c.value
      } else {
        return Either.Right((c.offset, s"Unsupported setting of ${n.name} in XPECT_SETUP"))
      }
    }
    if (n.name == "ThisFile") {
      return Either.Left(SetupFile(isThisFile = T, name = name, from = from))
    }
    if (name.isEmpty && from.isEmpty) {
      return Either.Right((n.offset, "A File without a path in XPECT_SETUP"))
    }
    return Either.Left(SetupFile(isThisFile = F, name = name, from = from))
  }

  /** The XPECT_SETUP section between start and end: `Suite <components>`. Kept are the suite and the
    * resources: those of the ResourceSet, then ThisFile and File components outside it, then ThisFile if
    * none was given (Xpect's ResourceSetDefaultsSetup). A Workspace only matters in Eclipse and is skipped;
    * any other component is reported as unsupported. */
  @pure def readSetup(text: Text, start: Z, end: Z): Either[(String, ISZ[SetupFile]), (Z, String)] = {
    var toks = ISZ[SetupTok]()
    var i = start
    while (i < end) {
      val c = text.cis(i)
      if (isLexSpace(c) || c == '*' || c == '/') {
        i = i + 1
      } else if (c == '{' || c == '}' || c == '=') {
        toks = toks :+ SetupTok(i, c, "")
        i = i + 1
      } else if (c == '"' || c == '\'') {
        var j = i + 1
        var cs = ISZ[C]()
        while (j < end && text.cis(j) != c) {
          if (text.cis(j) == '\\' && j + 1 < end) {
            j = j + 1
          }
          cs = cs :+ text.cis(j)
          j = j + 1
        }
        toks = toks :+ SetupTok(i, 's', conversions.String.fromCis(cs))
        i = j + 1
      } else if (isIdPart(c)) {
        var j = i
        while (j < end && (isIdPart(text.cis(j)) || text.cis(j) == '.')) {
          j = j + 1
        }
        toks = toks :+ SetupTok(i, 'i', text.substring(i, j))
        i = j
      } else {
        return Either.Right((i, s"Unexpected '$c' in XPECT_SETUP"))
      }
    }
    if (toks.isEmpty || toks(0).kind != 'i') {
      return Either.Right((start, "XPECT_SETUP without a test class"))
    }
    val parser = SetupParser(toks = toks, end = end, k = 1, error = None())
    val top = parser.assignments()
    parser.error match {
      case Some((o, m)) => return Either.Right((o, m))
      case _ =>
    }
    var inSet = ISZ[SetupFile]()
    var outside = ISZ[SetupFile]()
    var hasResourceSet = F
    for (n <- top) {
      if (n.name == "ResourceSet") {
        if (hasResourceSet) {
          return Either.Right((n.offset, "Only one ResourceSet can be configured"))
        }
        hasResourceSet = T
        for (f <- n.children) {
          if (f.name == "ThisFile" || f.name == "File") {
            setupFile(f) match {
              case Either.Left(sf) => inSet = inSet :+ sf
              case Either.Right((o, m)) => return Either.Right((o, m))
            }
          } else {
            return Either.Right((f.offset, s"Unsupported component '${f.name}' of the ResourceSet in XPECT_SETUP"))
          }
        }
      } else if (n.name == "ThisFile" || n.name == "File") {
        setupFile(n) match {
          case Either.Left(sf) => outside = outside :+ sf
          case Either.Right((o, m)) => return Either.Right((o, m))
        }
      } else if (n.name != "Workspace") {
        return Either.Right((n.offset, s"Unsupported component '${n.name}' in XPECT_SETUP"))
      }
    }
    var files = inSet ++ outside
    if (!ops.ISZOps(files).exists((f: SetupFile) => f.isThisFile)) {
      files = files :+ SetupFile(isThisFile = T, name = None(), from = None())
    }
    return Either.Left((toks(0).text, files))
  }
}
