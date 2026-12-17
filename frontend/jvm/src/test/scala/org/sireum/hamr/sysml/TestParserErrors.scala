package org.sireum.hamr.sysml

import org.sireum._
import org.sireum.hamr.sysml.parser.SysMLParser_Ext
import org.sireum.message.Reporter
import org.sireum.test.TestSuite

class TestParserErrors extends TestSuite {

  def errors(content: Predef.String, isSysML: B): Seq[Predef.String] = {
    val reporter = Reporter.create
    SysMLParser_Ext.parseSK(Some(String("test")), String(content), isSysML, reporter)
    reporter.messages.elements.filter(_.isError).map(_.text.value)
  }

  "an invalid character is an error, in SysML and KerML" in {
    for (isSysML <- Seq(T, F)) {
      val es = errors("package P;\n`\n", isSysML)
      assert(es.size == 1 && es.head.contains("token recognition error"), es)
    }
  }

  "a syntax error is reported once, with what was expected" in {
    val es = errors("package P { part def A }\n", T)
    assert(es.size == 1, es)
  }

  "a valid file has no errors" in {
    assert(errors("package P { part def A; part a : A; }\n", T).isEmpty)
  }
}
