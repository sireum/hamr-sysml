// #Sireum
package org.sireum.hamr.sysml.kerml.model

import org.sireum._

object FileCache {
  @strictpure def empty: FileCache = FileCache(HashMap.empty)
}

/** Files already loaded, by language and content (D11): a file is built once for its content, whatever its URI,
  * and an unchanged file is not built again. Only files that loaded without any message are kept, so that a
  * file with errors or warnings is loaded again and reports them. */
@record class FileCache(var files: HashMap[(B, String), ElementFile]) {

  @pure def size: Z = {
    return files.size
  }

  /** The file loaded before from this content in this language (SysML or KerML), with the URI given. */
  @pure def get(isSysML: B, content: String, uri: String): Option[ElementFile] = {
    files.get((isSysML, content)) match {
      case Some(f) => return Some(if (f.uri == uri) f else f(uri = uri))
      case _ => return None()
    }
  }

  def put(isSysML: B, content: String, file: ElementFile): Unit = {
    files = files + (isSysML, content) ~> file
  }
}
