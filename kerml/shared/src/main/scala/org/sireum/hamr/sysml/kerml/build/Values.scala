// #Sireum
package org.sireum.hamr.sysml.kerml.build

import org.sireum._
import org.sireum.hamr.sysml.kerml.model.Value

/** Names as the KerML specification's lexical rules write them: a basic name, or an unrestricted name in
  * single quotes with backslash escapes. */
object Names {

  /** The name a token spells: an unrestricted name without its quotes and escapes, a basic name as it is. */
  @pure def unquote(s: String): String = {
    val cs = conversions.String.toCis(s)
    if (cs.size < 2 || cs(0) != '\'' || cs(cs.size - 1) != '\'') {
      return s
    }
    return conversions.String.fromCis(unescape(ops.ISZOps(cs).slice(1, cs.size - 1)))
  }

  @pure def unescape(cs: ISZ[C]): ISZ[C] = {
    var r = ISZ[C]()
    var i: Z = 0
    while (i < cs.size) {
      if (cs(i) == '\\' && i + 1 < cs.size) {
        val e = cs(i + 1)
        r = r :+ (if (e == 'n') '\n' else if (e == 't') '\t' else if (e == 'r') '\r' else if (e == 'b') '\b'
        else if (e == 'f') '\f' else e)
        i = i + 2
      } else {
        r = r :+ cs(i)
        i = i + 1
      }
    }
    return r
  }

  /** The names in a qualified name (separated by "::" outside quotes), each unquoted. */
  @pure def segments(qualifiedName: String): ISZ[String] = {
    val cs = conversions.String.toCis(qualifiedName)
    var r = ISZ[String]()
    var b: Z = 0
    var i: Z = 0
    var quoted = F
    while (i < cs.size) {
      val c = cs(i)
      if (quoted) {
        if (c == '\\') {
          i = i + 1
        } else if (c == '\'') {
          quoted = F
        }
        i = i + 1
      } else if (c == '\'') {
        quoted = T
        i = i + 1
      } else if (c == ':' && i + 1 < cs.size && cs(i + 1) == ':') {
        r = r :+ unquote(trim(ops.ISZOps(cs).slice(b, i)))
        i = i + 2
        b = i
      } else {
        i = i + 1
      }
    }
    return r :+ unquote(trim(ops.ISZOps(cs).slice(b, cs.size)))
  }

  @pure def trim(cs: ISZ[C]): String = {
    return ops.StringOps(conversions.String.fromCis(cs)).trim
  }
}

/** Values of terminals and data type rules. Names and strings are kept as written, quotes and escapes
  * included, as the pilot's parser keeps them; its post-processors decode them later (phase 1, step 4).
  * Integers and reals are converted, as the pilot's value converters do while parsing. */
object Values {

  @pure def ofTerminal(terminal: String, text: String): String = {
    return text
  }

  @pure def ofRule(rule: String, text: String): String = {
    return text
  }

  @pure def int(text: String): Value = {
    Z(text) match {
      case Some(z) => return Value.Int(z)
      case _ => return Value.Str(text)
    }
  }

  @pure def real(text: String): Value = {
    F64(text) match {
      case Some(f) => return Value.Real(f)
      case _ => return Value.Str(text)
    }
  }
}
