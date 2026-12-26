// #Sireum
package org.sireum.hamr.sysml.adapter

import org.sireum._
import org.sireum.hamr.codegen.common.parsers.{SourceText, Span}

@enum object SysmlTokenKind {
  /** an identifier or a keyword (`RULE_ID` and the keyword literals) */
  "Name"
  /** `'…'` (`RULE_UNRESTRICTED_NAME`; `'->:'` and the like) */
  "Unrestricted"
  /** `RULE_DECIMAL_VALUE` or `RULE_EXP_VALUE` */
  "Number"
  /** `"…"` (`RULE_STRING_VALUE`; `"GUMBO"` too) */
  "Str"
  /** a punctuation or operator literal of the grammar, longest first (`@spec`, `::>`, `..`, `#`, …) */
  "Punct"
  // `/*{`, the opening of a GUMBO annex
  "AnnexOpen"
  // `}*/`, the closing of a GUMBO annex
  "AnnexClose"
  // `/* … */` (`RULE_REGULAR_COMMENT`: a token of the default channel, the body of a comment element)
  "RegularComment"
}

// The default-channel tokens of a SysML file, in source order (`starts` ascending; whitespace and the hidden `//` and
// `//* … */` notes are skipped and counted in `hidden`), and the lexical errors: a character no token can start with,
// or an unterminated string or unrestricted name.
@datatype class SysmlTokens(val kinds: ISZ[SysmlTokenKind.Type],
                            val starts: ISZ[Z],
                            val ends: ISZ[Z],
                            val hidden: Z,
                            val errors: ISZ[(Span, String)]) {

  @strictpure def size: Z = starts.size

  /** the index of the token starting at `offset`, or -1 */
  @pure def indexAt(offset: Z): Z = {
    val k = firstAtOrAfter(offset)
    return if (k < starts.size && starts(k) == offset) k else -1
  }

  /** the index of the first token starting at or after `offset` (`size` if none) */
  @pure def firstAtOrAfter(offset: Z): Z = {
    var lo: Z = 0
    var hi: Z = starts.size
    while (lo < hi) {
      val mid = (lo + hi) / 2
      if (starts(mid) < offset) {
        lo = mid + 1
      } else {
        hi = mid
      }
    }
    return lo
  }

  /** the index of the token ending at `offset`, or -1 (`ends` ascends as `starts` does) */
  @pure def endsAt(offset: Z): Z = {
    var lo: Z = 0
    var hi: Z = ends.size
    while (lo < hi) {
      val mid = (lo + hi) / 2
      if (ends(mid) < offset) {
        lo = mid + 1
      } else {
        hi = mid
      }
    }
    return if (lo < ends.size && ends(lo) == offset) lo else -1
  }

  @strictpure def span(k: Z): Span = Span(starts(k), ends(k) - starts(k))
}

// A minimal lexer of SysML v2 as hamr/sysml's ANTLR grammar defines it (`SysMLv2.g4` of hamr-sysml-parser at `b6b9667`,
// the version `versions.properties` pins, 4.20261225.b6b9667): used only to find where tokens end, since the front
// end's positions end at the start of a rule's last token (`RobustParsers-requirements.md` §7.11), and to find the
// GUMBO annex delimiters, which the front end keeps no position for. It follows the grammar's lexer rules, ANTLR's
// longest match included: `/*` followed by `{` is the annex opening `/*{`, never a comment; any other `/*` is a comment
// to the first `*/` after it (`RULE_REGULAR_COMMENT`; `/**/` is one); `//*` starts a note running to the next `*/`; any
// other `//` starts a note running to the end of the line and taking the line break (`\r\n` or `\n`), so `//` at the
// end of a line takes no more than that line (an unterminated `//*` is the note `//`); escapes in strings and
// unrestricted names are `\b \t \n \f \r \" \' \\`; `1e5` is one number. Where no rule matches, ANTLR reports an error
// and skips one character, and so does this lexer. Offsets are code points, as ANTLR's are (`CharStreams.fromReader`).
// Linear; never halts.
object SysmlLexer {

  /** the grammar's punctuation and operator literals that are not words, longest first */
  val puncts: ISZ[String] = ISZ(
    "@strictpure", "@pure", "@spec",
    "!==", "::>", ":>>", "===",
    "!=", "**", "->", "..", ".?", "::", ":=", ":>", "<=", "==", "=>", ">=", "??", "@@",
    "#", "$", "%", "&", "(", ")", "*", "+", ",", "-", ".", "/", ":", ";", "<", "=", ">", "?", "@", "[", "]", "^",
    "{", "|", "}", "~")

  val punctCis: ISZ[ISZ[C]] = for (p <- puncts) yield conversions.String.toCis(p)

  @strictpure def isIdStart(c: C): B = ('a' <= c && c <= 'z') || ('A' <= c && c <= 'Z') || c == '_'

  @strictpure def isIdPart(c: C): B = isIdStart(c) || isDigit(c)

  @strictpure def isDigit(c: C): B = '0' <= c && c <= '9'

  @strictpure def isEscape(c: C): B =
    c == 'b' || c == 't' || c == 'n' || c == 'f' || c == 'r' || c == '"' || c == '\'' || c == '\\'

  // the offset of the first `*` of the first `*/` at or after `from`, or -1
  @pure def findCommentEnd(cis: ISZ[C], from: Z): Z = {
    var j = from
    while (j + 1 < cis.size) {
      if (cis(j) == '*' && cis(j + 1) == '/') {
        return j
      }
      j = j + 1
    }
    return -1
  }

  /** the end of the quoted token (a string if `q` is `"`, an unrestricted name if `'`) starting at `i`, or -1 if it is
    * not closed or holds an escape the grammar does not allow */
  @pure def quotedEnd(cis: ISZ[C], i: Z, q: C): Z = {
    var j = i + 1
    while (j < cis.size) {
      val c = cis(j)
      if (c == '\\') {
        if (j + 1 < cis.size && isEscape(cis(j + 1))) {
          j = j + 2
        } else {
          return -1
        }
      } else if (c == q) {
        return j + 1
      } else {
        j = j + 1
      }
    }
    return -1
  }

  /** the length of the longest punctuation literal at `i`, or 0 */
  @pure def punctAt(cis: ISZ[C], i: Z): Z = {
    for (p <- punctCis) {
      if (i + p.size <= cis.size) {
        var k: Z = 0
        while (k < p.size && cis(i + k) == p(k)) {
          k = k + 1
        }
        if (k == p.size) {
          return p.size
        }
      }
    }
    return 0
  }

  def lex(source: SourceText): SysmlTokens = {
    val cis = source.cis
    val n = cis.size
    val kinds = Buffer.createWithCapacity[SysmlTokenKind.Type](n / 4 + 1, SysmlTokenKind.Name)
    val starts = Buffer.createWithCapacity[Z](n / 4 + 1, 0)
    val ends = Buffer.createWithCapacity[Z](n / 4 + 1, 0)
    var errors = ISZ[(Span, String)]()
    var hidden: Z = 0
    var i: Z = 0

    def tok(kind: SysmlTokenKind.Type, end: Z): Unit = {
      kinds.append(kind)
      starts.append(i)
      ends.append(end)
      i = end
    }

    def error(msg: String): Unit = {
      // as ANTLR's lexer: report, skip one character, lex on
      errors = errors :+ ((Span(i, 1), msg))
      i = i + 1
    }

    while (i < n) {
      val c = cis(i)
      if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
        i = i + 1
      } else if (c == '/' && i + 1 < n && cis(i + 1) == '/') {
        hidden = hidden + 1
        val e: Z = if (i + 2 < n && cis(i + 2) == '*') findCommentEnd(cis, i + 3) else -1
        if (e >= 0) {
          // `RULE_ML_NOTE: '//*' .*? '*/'`
          i = e + 2
        } else {
          // `RULE_SL_NOTE: '//' (~('\n' | '\r' | '*') ~('\n' | '\r')*)? ('\r'? '\n')?`: the rest of the line, unless it
          // starts with `*` (an unterminated `//*` is the note `//`, then `*` …), and the line break
          var j = i + 2
          if (j < n && cis(j) != '*') {
            while (j < n && cis(j) != '\n' && cis(j) != '\r') {
              j = j + 1
            }
          }
          if (j + 1 < n && cis(j) == '\r' && cis(j + 1) == '\n') {
            j = j + 2
          } else if (j < n && cis(j) == '\n') {
            j = j + 1
          }
          i = j
        }
      } else if (c == '/' && i + 2 < n && cis(i + 1) == '*' && cis(i + 2) == '{') {
        tok(SysmlTokenKind.AnnexOpen, i + 3)
      } else if (c == '/' && i + 2 < n && cis(i + 1) == '*' && findCommentEnd(cis, i + 2) >= 0) {
        tok(SysmlTokenKind.RegularComment, findCommentEnd(cis, i + 2) + 2)
      } else if (c == '}' && i + 2 < n && cis(i + 1) == '*' && cis(i + 2) == '/') {
        tok(SysmlTokenKind.AnnexClose, i + 3)
      } else if (c == '"' || c == '\'') {
        val e = quotedEnd(cis, i, c)
        if (e < 0) {
          error(if (c == '"') "Unterminated string, or an escape the grammar does not allow" else
            "Unterminated unrestricted name, or an escape the grammar does not allow")
        } else {
          tok(if (c == '"') SysmlTokenKind.Str else SysmlTokenKind.Unrestricted, e)
        }
      } else if (isDigit(c)) {
        var j = i + 1
        while (j < n && isDigit(cis(j))) {
          j = j + 1
        }
        if (j < n && (cis(j) == 'e' || cis(j) == 'E')) {
          var k = j + 1
          if (k < n && (cis(k) == '+' || cis(k) == '-')) {
            k = k + 1
          }
          if (k < n && isDigit(cis(k))) {
            while (k < n && isDigit(cis(k))) {
              k = k + 1
            }
            j = k
          }
        }
        tok(SysmlTokenKind.Number, j)
      } else if (isIdStart(c)) {
        var j = i + 1
        while (j < n && isIdPart(cis(j))) {
          j = j + 1
        }
        tok(SysmlTokenKind.Name, j)
      } else {
        val l = punctAt(cis, i)
        if (l > 0) {
          tok(SysmlTokenKind.Punct, i + l)
        } else {
          error(s"Token recognition error at '${ops.StringOps.Ext.nativeSubstring(cis, i, i + 1)}'")
        }
      }
    }
    return SysmlTokens(kinds = kinds.toIS, starts = starts.toIS, ends = ends.toIS, hidden = hidden, errors = errors)
  }
}
