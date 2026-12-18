// #Sireum
package org.sireum.hamr.sysml.kerml.xtext

import org.sireum._

/** The subset of Xtext grammars that the pilot's grammars use, for generating the element builder
  * (doc/SysmlResolver-design.md, phase 1 plan): parser, fragment, enum and terminal rules; groups,
  * alternatives and cardinalities; keywords and rule calls; assignments (=, +=, ?=) of keywords, rule calls,
  * cross references and alternatives of these; and actions {T} and {T.f += current} (or =). Syntactic
  * predicates (=> and ->) are dropped: they only guide parsing. Rule parameters, unordered groups and
  * semantic predicates are not supported. */
@datatype trait GElem

object GElem {

  @datatype class Alt(val alts: ISZ[GElem]) extends GElem

  @datatype class Group(val elems: ISZ[GElem]) extends GElem

  /** card is "?", "*" or "+". */
  @datatype class Card(val elem: GElem, val card: String) extends GElem

  @datatype class Keyword(val text: String) extends GElem

  @datatype class Call(val rule: String) extends GElem

  /** op is "=", "+=" or "?=". */
  @datatype class Assign(val feature: String, val op: String, val terminal: GElem) extends GElem

  /** A cross reference [typ | rule]; rule is "ID" when not written. */
  @datatype class XRef(val typ: String, val rule: String) extends GElem

  /** {typ} or {typ.feature op current}. */
  @datatype class Action(val typ: String, val featureOpt: Option[String], val opOpt: Option[String]) extends GElem

}

@enum object RuleKind {
  "Parser"
  "Fragment"
  "Enum"
  "Terminal"
}

/** A rule. returnsOpt is the returned type as written (such as "SysML::Type"). For parser and fragment
  * rules, body is the rule's body; for enum rules, literals are (literal name, keyword); terminal rules
  * keep only their name. */
@datatype class GRule(val name: String,
                      val kind: RuleKind.Type,
                      val returnsOpt: Option[String],
                      val body: GElem,
                      val literals: ISZ[(String, String)])

/** A grammar: its name, the grammars it is declared "with", and its rules in order. */
@datatype class Grammar(val name: String, val withs: ISZ[String], val rules: ISZ[GRule]) {

  @pure def rule(name: String): Option[GRule] = {
    for (r <- rules if r.name == name) {
      return Some(r)
    }
    return None()
  }
}

object Xtext {

  @datatype class Token(val kind: String, val text: String, val offset: Z)

  /** Tokens: "id", "str" (with its quotes), "op"; whitespace and comments dropped. */
  @pure def tokenize(text: String): ISZ[Token] = {
    val cs = conversions.String.toCis(text)
    val n = cs.size
    var r = ISZ[Token]()
    var i: Z = 0
    @strictpure def isIdStart(c: C): B = ('a' <= c && c <= 'z') || ('A' <= c && c <= 'Z') || c == '_'
    @strictpure def isIdPart(c: C): B = isIdStart(c) || ('0' <= c && c <= '9')
    @strictpure def str(b: Z, e: Z): String = conversions.String.fromCis(ops.ISZOps(cs).slice(b, e))
    while (i < n) {
      val c = cs(i)
      if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
        i = i + 1
      } else if (c == '/' && i + 1 < n && cs(i + 1) == '*') {
        i = i + 2
        while (i + 1 < n && !(cs(i) == '*' && cs(i + 1) == '/')) {
          i = i + 1
        }
        i = i + 2
      } else if (c == '/' && i + 1 < n && cs(i + 1) == '/') {
        while (i < n && cs(i) != '\n') {
          i = i + 1
        }
      } else if (c == '\'' || c == '"') {
        val b = i
        i = i + 1
        while (i < n && cs(i) != c) {
          if (cs(i) == '\\') {
            i = i + 1
          }
          i = i + 1
        }
        i = i + 1
        r = r :+ Token("str", str(b, i), b)
      } else if (isIdStart(c) || (c == '^' && i + 1 < n && isIdStart(cs(i + 1)))) {
        val b = i
        i = i + 1
        while (i < n && isIdPart(cs(i))) {
          i = i + 1
        }
        r = r :+ Token("id", str(b, i), b)
      } else {
        val two: String = if (i + 1 < n) str(i, i + 2) else ""
        if (two == "+=" || two == "?=" || two == "=>" || two == "->" || two == "::") {
          r = r :+ Token("op", two, i)
          i = i + 2
        } else {
          r = r :+ Token("op", str(i, i + 1), i)
          i = i + 1
        }
      }
    }
    return r
  }

  /** The text of a string token, without quotes and with Xtext's escapes undone. */
  @pure def unquote(s: String): String = {
    val cs = conversions.String.toCis(s)
    var r = ISZ[C]()
    var i: Z = 1
    while (i < cs.size - 1) {
      if (cs(i) == '\\' && i + 1 < cs.size - 1) {
        val e = cs(i + 1)
        r = r :+ (if (e == 'n') '\n' else if (e == 't') '\t' else if (e == 'r') '\r' else e)
        i = i + 2
      } else {
        r = r :+ cs(i)
        i = i + 1
      }
    }
    return conversions.String.fromCis(r)
  }

  def parse(text: String): Either[Grammar, String] = {
    val p = Reader(tokenize(text), 0, None())
    val g = p.grammar()
    p.errorOpt match {
      case Some(e) => return Either.Right(e)
      case _ => return Either.Left(g)
    }
  }

  @record class Reader(val toks: ISZ[Token], var i: Z, var errorOpt: Option[String]) {

    @pure def peek(k: Z): String = {
      return if (i + k < toks.size) toks(i + k).text else ""
    }

    @pure def peekKind(k: Z): String = {
      return if (i + k < toks.size) toks(i + k).kind else ""
    }

    @pure def atEnd: B = {
      return i >= toks.size || errorOpt.nonEmpty
    }

    def fail(msg: String): Unit = {
      if (errorOpt.isEmpty) {
        val at: String = if (i < toks.size) s"'${toks(i).text}' at offset ${toks(i).offset}" else "the end"
        errorOpt = Some(s"$msg, at $at")
      }
      i = toks.size
    }

    def eat(expected: String): String = {
      if (i >= toks.size) {
        fail(s"'$expected' expected")
        return ""
      }
      val t = toks(i).text
      if (expected != "" && t != expected) {
        fail(s"'$expected' expected")
        return ""
      }
      i = i + 1
      return t
    }

    /** A qualified name: ids joined by "::", or by "." when what follows is not an assignment of the
      * action form {T.f += current}. */
    def qname(): String = {
      var n = eat("")
      var more = T
      while (more && !atEnd) {
        if (peek(0) == "::") {
          n = s"$n${eat("::")}${eat("")}"
        } else if (peek(0) == "." && peekKind(1) == "id" && peek(2) != "=" && peek(2) != "+=") {
          n = s"$n${eat(".")}${eat("")}"
        } else {
          more = F
        }
      }
      return n
    }

    def skipParens(): Unit = {
      eat("(")
      while (!atEnd && peek(0) != ")") {
        eat("")
      }
      eat(")")
    }

    def grammar(): Grammar = {
      var name: String = ""
      var withs = ISZ[String]()
      var rules = ISZ[GRule]()
      while (!atEnd) {
        val v = peek(0)
        if (v == "grammar") {
          eat("grammar")
          name = qname()
          if (peek(0) == "with") {
            eat("with")
            withs = withs :+ qname()
            while (peek(0) == ",") {
              eat(",")
              withs = withs :+ qname()
            }
          }
          if (peek(0) == "hidden") {
            eat("hidden")
            skipParens()
          }
        } else if (v == "import" || v == "generate") {
          eat("")
          if (v == "generate") {
            eat("")
          }
          eat("") // the URI
          if (peek(0) == "as") {
            eat("as")
            eat("")
          }
        } else if (v == "@") {
          eat("@")
          eat("")
        } else {
          rules = rules :+ rule()
        }
      }
      return Grammar(name, withs, rules)
    }

    def rule(): GRule = {
      var kind: RuleKind.Type = RuleKind.Parser
      if (peek(0) == "fragment") {
        eat("fragment")
        kind = RuleKind.Fragment
      } else if (peek(0) == "enum") {
        eat("enum")
        kind = RuleKind.Enum
      } else if (peek(0) == "terminal") {
        eat("terminal")
        kind = RuleKind.Terminal
        if (peek(0) == "fragment") {
          eat("fragment")
        }
      }
      val name = eat("")
      var returnsOpt: Option[String] = None()
      if (peek(0) == "returns") {
        eat("returns")
        returnsOpt = Some(qname())
      }
      if (peek(0) == "hidden") {
        eat("hidden")
        skipParens()
      }
      if (kind == RuleKind.Fragment && peek(0) == "*") {
        eat("*")
      }
      eat(":")
      if (kind == RuleKind.Terminal) {
        while (!atEnd && peek(0) != ";") {
          eat("")
        }
        eat(";")
        return GRule(name = name, kind = kind, returnsOpt = returnsOpt, body = GElem.Group(ISZ()), literals = ISZ())
      }
      if (kind == RuleKind.Enum) {
        var literals = ISZ[(String, String)]()
        var more = T
        while (more && !atEnd) {
          val lit = eat("")
          var kw = lit
          if (peek(0) == "=") {
            eat("=")
            kw = unquote(eat(""))
          }
          literals = literals :+ ((lit, kw))
          if (peek(0) == "|") {
            eat("|")
          } else {
            more = F
          }
        }
        eat(";")
        return GRule(name = name, kind = kind, returnsOpt = returnsOpt, body = GElem.Group(ISZ()), literals = literals)
      }
      val body = alternatives()
      eat(";")
      return GRule(name = name, kind = kind, returnsOpt = returnsOpt, body = body, literals = ISZ())
    }

    def alternatives(): GElem = {
      var groups = ISZ[GElem](group())
      while (!atEnd && peek(0) == "|") {
        eat("|")
        groups = groups :+ group()
      }
      return if (groups.size == 1) groups(0) else GElem.Alt(groups)
    }

    def group(): GElem = {
      var elems = ISZ[GElem]()
      while (!atEnd && peek(0) != "|" && peek(0) != ")" && peek(0) != ";") {
        elems = elems :+ element()
      }
      return GElem.Group(elems)
    }

    def element(): GElem = {
      if (peek(0) == "=>" || peek(0) == "->") {
        eat("")
      }
      val e = primary()
      if (peek(0) == "?" || peek(0) == "*" || peek(0) == "+") {
        return GElem.Card(e, eat(""))
      }
      return e
    }

    def terminal(): GElem = {
      if (peek(0) == "=>" || peek(0) == "->") {
        eat("")
      }
      if (peekKind(0) == "str") {
        return GElem.Keyword(unquote(eat("")))
      }
      if (peek(0) == "[") {
        eat("[")
        val typ = qname()
        var r: String = "ID"
        if (peek(0) == "|") {
          eat("|")
          r = qname()
        }
        eat("]")
        return GElem.XRef(typ, r)
      }
      if (peek(0) == "(") {
        eat("(")
        var alts = ISZ[GElem](GElem.Group(ISZ(terminal())))
        while (!atEnd && peek(0) == "|") {
          eat("|")
          alts = alts :+ GElem.Group(ISZ(terminal()))
        }
        eat(")")
        return GElem.Alt(alts)
      }
      if (peekKind(0) == "id") {
        return GElem.Call(qname())
      }
      fail("a keyword, rule call, cross reference or ( expected")
      return GElem.Group(ISZ())
    }

    def primary(): GElem = {
      if (peek(0) == "(") {
        eat("(")
        val e = alternatives()
        eat(")")
        return e
      }
      if (peek(0) == "{") {
        eat("{")
        val typ = qname()
        var featureOpt: Option[String] = None()
        var opOpt: Option[String] = None()
        if (peek(0) == ".") {
          eat(".")
          featureOpt = Some(eat(""))
          opOpt = Some(eat(""))
          eat("current")
        }
        eat("}")
        return GElem.Action(typ, featureOpt, opOpt)
      }
      if (peekKind(0) == "str") {
        return GElem.Keyword(unquote(eat("")))
      }
      if (peekKind(0) == "id" && (peek(1) == "=" || peek(1) == "+=" || peek(1) == "?=")) {
        val feature = eat("")
        val op = eat("")
        return GElem.Assign(feature, op, terminal())
      }
      if (peekKind(0) == "id") {
        return GElem.Call(qname())
      }
      fail("an element expected")
      return GElem.Group(ISZ())
    }
  }

  /** e and every element inside it, depth first. */
  @pure def elements(e: GElem): ISZ[GElem] = {
    e match {
      case e: GElem.Alt => return ISZ[GElem](e) ++ (for (a <- e.alts; x <- elements(a)) yield x)
      case e: GElem.Group => return ISZ[GElem](e) ++ (for (a <- e.elems; x <- elements(a)) yield x)
      case e: GElem.Card => return ISZ[GElem](e) ++ elements(e.elem)
      case e: GElem.Assign => return ISZ[GElem](e) ++ elements(e.terminal)
      case _ => return ISZ(e)
    }
  }
}
