// #Sireum
package org.sireum.hamr.sysml.symbol

import org.sireum._
import org.sireum.hamr.ir.SysmlAst.Visibility
import org.sireum.hamr.ir.{ResolvedInfo, Type, Typed}
import org.sireum.hamr.sysml.stipe
import org.sireum.hamr.sysml.stipe.TypeHierarchy
import org.sireum.hamr.sysml.symbol.Resolver.{NameMap, TypeMap}
import org.sireum.hamr.{ir => SAST}
import org.sireum.message.Position

@datatype trait Scope {
  @pure def packageName: ISZ[String]

  @pure def outerOpt: Option[Scope]

  @pure def resolveName(th: TypeHierarchy, name: ISZ[String]): Option[Info]

  @pure def resolveType(th: TypeHierarchy, name: ISZ[String]): Option[TypeInfo]

  //@pure def resolveIndex(id: String): Option[SAST.Typed]

  //@pure def returnOpt: Option[SAST.Typed]

  @pure def thisOpt: Option[SAST.Typed]
}

object Scope {

  object Local {
    @pure def create(outer: Scope): Local = {
      return Local(HashMap.empty, HashMap.empty, None(), Some(outer))
    }
  }

  @datatype class Local(val nameMap: HashMap[String, Info],
                        val typeMap: HashMap[String, TypeInfo],
                        val localThisOpt: Option[SAST.Typed],
                        val outerOpt: Option[Scope]) extends Scope {

    @pure override def packageName: ISZ[String] = {
      outerOpt match {
        case Some(outer) => return outer.packageName
        case _ => return ISZ()
      }
    }

    @pure override def thisOpt: Option[SAST.Typed] = {
      localThisOpt match {
        case r@Some(_) => return r
        case _ =>
          outerOpt match {
            case Some(outer) => return outer.thisOpt
            case _ => return None()
          }
      }
    }

    @pure override def resolveName(th: stipe.TypeHierarchy,
                                   name: ISZ[String]): Option[Info] = {
      if (ops.ISZOps(name).contains("Dispatch_Protocol")) {
        assert(T)
      }
      if (name.size == 1) {
        val infoOpt = nameMap.get(name(0))
        if (infoOpt.nonEmpty) {
          return infoOpt
        }
      }
      outerOpt match {
        case Some(scope) => return scope.resolveName(th, name)
        case _ => return None()
      }
    }

    @pure override def resolveType(th: TypeHierarchy, name: ISZ[String]): Option[TypeInfo] = {
      if (name.size == z"1") {
        val typeInfoOpt = typeMap.get(name(0))
        if (typeInfoOpt.nonEmpty) {
          return typeInfoOpt
        }
      }
      outerOpt match {
        case Some(scope) => return scope.resolveType(th, name)
        case _ => return None()
      }
    }
  }

  @datatype class Global(val packageName: ISZ[String], val imports: ISZ[SAST.SysmlAst.Import], val enclosingName: ISZ[String])
    extends Scope {

    override def outerOpt: Option[Scope] = {
      return None()
    }

    @pure override def thisOpt: Option[SAST.Typed] = {
      return None()
    }

    override def resolveName(th: TypeHierarchy, name: ISZ[String]): Option[Info] = {
      return resolveNameMemoized(th, name)
    }

    @memoize def resolveNameMemoized(@hidden th: TypeHierarchy,
                                     name: ISZ[String]): Option[Info] = {
      resolveQName(th, name, LookupKind.Name) match {
        case Some(n) => return th.nameMap.get(n)
        case _ => return None()
      }
    }

    override def resolveType(th: TypeHierarchy, name: ISZ[String]): Option[TypeInfo] = {
      return resolveTypeMemoized(th, name)
    }

    @memoize def resolveTypeMemoized(th: TypeHierarchy,
                                     name: ISZ[String]): Option[TypeInfo] = {
      resolveQName(th, name, LookupKind.Type) match {
        case Some(n) => return th.typeMap.get(n)
        case _ => return None()
      }
    }

    /** The full name of the element of the kind that name denotes here: looked up from the innermost enclosing
      * namespace outward, then from the root (Lookup.lexical). The innermost is enclosingName, or the package if
      * enclosingName is outside it (a package's own members' scope has the package's owner as enclosingName). */
    @pure def resolveQName(th: TypeHierarchy, name: ISZ[String], kind: LookupKind.Type): Option[ISZ[String]] = {
      val ns: ISZ[String] = if (enclosingName.size >= packageName.size) enclosingName else packageName
      return Lookup.lexical(th = th, ns = ns, name = name, kind = kind, noImportsOf = ISZ(), depth = 0)
    }
  }
}

/** What a name must denote: an element of the name map (Name), of the type map (Type), or a namespace, in
  * either (Namespace). */
@enum object LookupKind {
  "Name"
  "Type"
  "Namespace"
}

/** Lookup of names through namespaces, as SysML v2 orders it. From a namespace, a name's first segment is looked up
  * in it and then in each enclosing namespace, innermost first: at each, its own members and aliases, then the
  * members its imports bring, in order; then at the root. The first namespace where the first segment is found
  * decides: the rest of the name is looked up as members from there, and if one is missing the name denotes nothing
  * (an owned namespace hides an imported or outer one of the same name). A member of a namespace, seen from outside
  * it (a qualified name's later segments, or what an import brings), is its own member, else its public alias's
  * target, else the first that one of its public imports brings. An import's target is looked up from the importing
  * namespace without that namespace's imports. Where two imports bring different elements with the same name, the
  * first import wins (the pilot's choice; the KerML specification makes neither visible). Lookups more than maxDepth
  * namespaces, imports or aliases deep (a cycle) find nothing. */
object Lookup {

  val maxDepth: Z = 64

  /** Whether name is declared as an element of the kind (an alias is not one: its target is). */
  @pure def has(th: TypeHierarchy, name: ISZ[String], kind: LookupKind.Type): B = {
    val inNames: B = th.nameMap.get(name) match {
      case Some(_: Info.Alias) => F
      case Some(_) => T
      case _ => F
    }
    kind match {
      case LookupKind.Name => return inNames
      case LookupKind.Type => return th.typeMap.contains(name)
      case LookupKind.Namespace => return inNames || th.typeMap.contains(name)
    }
  }

  /** The kind a name's first segment must denote: the name's kind for a one-segment name, else a namespace. */
  @strictpure def firstKind(name: ISZ[String], kind: LookupKind.Type): LookupKind.Type =
    if (name.size == 1) kind else LookupKind.Namespace

  /** The full name of the element of the kind that name denotes from namespace ns (a full name; empty for the root):
    * its first segment looked up in ns and each enclosing namespace, innermost first (own members and aliases, then
    * what the namespace's imports bring, unless it is noImportsOf), then at the root; the rest as members of the
    * first (memberPath). */
  @pure def lexical(th: TypeHierarchy, ns: ISZ[String], name: ISZ[String], kind: LookupKind.Type,
                    noImportsOf: ISZ[String], depth: Z): Option[ISZ[String]] = {
    if (name.isEmpty || depth > maxDepth) {
      return None()
    }
    val fk = firstKind(name, kind)
    var en = ns
    while (en.nonEmpty) {
      val n0 = en :+ name(0)
      if (has(th, n0, fk)) {
        return rest(th = th, first = n0, name = name, kind = kind, depth = depth + 1)
      }
      th.nameMap.get(n0) match {
        case Some(a: Info.Alias) =>
          aliasTarget(th, a, fk, depth + 1) match {
            case Some(target) => return rest(th = th, first = target, name = name, kind = kind, depth = depth + 1)
            case _ => return None()
          }
        case _ =>
      }
      if (en != noImportsOf) {
        th.nameMap.get(en) match {
          case Some(p: Info.Package) =>
            for (im <- p.imports) {
              val r = viaImport(th = th, im = im, owner = en, name = name, kind = kind, depth = depth + 1)
              if (r.nonEmpty) {
                return r
              }
            }
          case _ =>
        }
      }
      en = ops.ISZOps(en).dropRight(1)
    }
    return qualified(th, name, kind, depth + 1)
  }

  /** The full name of the element of the kind that name denotes from the root: a declared full name; else its first
    * segment a root element or root alias, the rest members of it (memberPath). */
  @pure def qualified(th: TypeHierarchy, name: ISZ[String], kind: LookupKind.Type, depth: Z): Option[ISZ[String]] = {
    if (name.isEmpty || depth > maxDepth) {
      return None()
    }
    if (has(th, name, kind)) {
      return Some(name)
    }
    val n0: ISZ[String] = ISZ(name(0))
    val fk = firstKind(name, kind)
    if (has(th, n0, fk)) {
      return rest(th = th, first = n0, name = name, kind = kind, depth = depth + 1)
    }
    th.nameMap.get(n0) match {
      case Some(a: Info.Alias) =>
        aliasTarget(th, a, fk, depth + 1) match {
          case Some(target) => return rest(th = th, first = target, name = name, kind = kind, depth = depth + 1)
          case _ => return None()
        }
      case _ => return None()
    }
  }

  /** The full name that name denotes once its first segment is found as first: first itself for a one-segment
    * name, else the rest of name as members of first (memberPath). */
  @pure def rest(th: TypeHierarchy, first: ISZ[String], name: ISZ[String], kind: LookupKind.Type, depth: Z): Option[ISZ[String]] = {
    if (name.size == 1) {
      return Some(first)
    }
    return memberPath(th = th, ns = first, ids = ops.ISZOps(name).drop(1), kind = kind, depth = depth)
  }

  /** The full name of the element of the kind that ids denote as members of namespace ns, each a member (member) of
    * the one before, the last of the kind. */
  @pure def memberPath(th: TypeHierarchy, ns: ISZ[String], ids: ISZ[String], kind: LookupKind.Type, depth: Z): Option[ISZ[String]] = {
    var cur = ns
    var i: Z = 0
    while (i < ids.size) {
      val k: LookupKind.Type = if (i == ids.size - 1) kind else LookupKind.Namespace
      member(th = th, ns = cur, id = ids(i), kind = k, depth = depth + 1) match {
        case Some(n) => cur = n
        case _ => return None()
      }
      i = i + 1
    }
    return Some(cur)
  }

  /** The full name of the element of the kind that namespace ns (a full name) has as member id, seen from outside ns:
    * its own, else its public alias's target, else the first that one of its public imports brings, in order. */
  @pure def member(th: TypeHierarchy, ns: ISZ[String], id: String, kind: LookupKind.Type, depth: Z): Option[ISZ[String]] = {
    if (depth > maxDepth) {
      return None()
    }
    val n = ns :+ id
    if (has(th, n, kind)) {
      return Some(n)
    }
    th.nameMap.get(n) match {
      case Some(a: Info.Alias) if a.visibility == Visibility.Public => return aliasTarget(th, a, kind, depth + 1)
      case _ =>
    }
    th.nameMap.get(ns) match {
      case Some(p: Info.Package) =>
        for (im <- p.imports if im.visibility == Visibility.Public) {
          val r = viaImport(th = th, im = im, owner = ns, name = ISZ(id), kind = kind, depth = depth + 1)
          if (r.nonEmpty) {
            return r
          }
        }
      case _ =>
    }
    return None()
  }

  /** The full name of the element of the kind that name denotes through import im of namespace owner: for `X::*`,
    * name as members of X (memberPath); for `X::Y`, Y and the rest of name as its members, if name's first segment
    * is Y. X (or X::Y) is looked up from owner without owner's imports (lexical). */
  @pure def viaImport(th: TypeHierarchy, im: SAST.SysmlAst.Import, owner: ISZ[String], name: ISZ[String],
                      kind: LookupKind.Type, depth: Z): Option[ISZ[String]] = {
    if (name.isEmpty || depth > maxDepth) {
      return None()
    }
    val target = Util.ids2string(im.name.ids)
    if (im.all) {
      halt("'all' imports are not currently supported")
    }
    if (im.starStar) {
      halt("'**' imports are not currently supported")
    }
    if (target.isEmpty) {
      return None()
    }
    if (im.star) {
      lexical(th = th, ns = owner, name = target, kind = LookupKind.Namespace, noImportsOf = owner,
        depth = depth + 1) match {
        case Some(x) => return memberPath(th = th, ns = x, ids = name, kind = kind, depth = depth + 1)
        case _ => return None()
      }
    }
    if (target(target.size - 1) != name(0)) {
      return None()
    }
    lexical(th = th, ns = owner, name = target, kind = firstKind(name, kind), noImportsOf = owner,
      depth = depth + 1) match {
      case Some(y) => return rest(th = th, first = y, name = name, kind = kind, depth = depth + 1)
      case _ => return None()
    }
  }

  /** The full name of the element of the kind that alias a's target denotes, looked up from the namespace that
    * declares a (lexical, with all of its imports, wherever they are declared). */
  @pure def aliasTarget(th: TypeHierarchy, a: Info.Alias, kind: LookupKind.Type, depth: Z): Option[ISZ[String]] = {
    return lexical(th = th, ns = a.owner, name = a.target, kind = kind, noImportsOf = ISZ(), depth = depth + 1)
  }
}

@datatype trait Info {
  @pure def name: ISZ[String]

  @pure def posOpt: Option[Position]

  def typedOpt: Option[SAST.Typed]

  def resOpt: Option[SAST.ResolvedInfo]
}

object Info {
  /** An alias, `alias id for target;`, in namespace owner: target as written, looked up from owner
    * (Lookup.aliasTarget); outside owner only a public alias is visible. */
  @datatype class Alias(val owner: ISZ[String],
                        val id: String,
                        val target: ISZ[String],
                        val visibility: SAST.SysmlAst.Visibility.Type,
                        val posOpt: Option[Position]) extends Info {
    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def typedOpt: Option[SAST.Typed] = {
      return None()
    }

    @pure override def resOpt: Option[SAST.ResolvedInfo] = {
      return None()
    }
  }

  @datatype class Package (val name: ISZ[String],
                           val imports: ISZ[SAST.SysmlAst.Import],
                           val typedOpt: Option[SAST.Typed],
                           val resOpt: Option[SAST.ResolvedInfo]) extends Info {
    @pure override def posOpt: Option[Position]= {
      return None()
    }
  }

  object EnumDefinition {
    //val elementTypeSuffix: String = "Type"
  }

  @datatype class EnumDefinition(val name: ISZ[String],
                                 val elements: Map[String, SAST.ResolvedInfo],
                                 val typedOpt: Option[SAST.Typed],
                                 val resOpt: Option[SAST.ResolvedInfo],
                                 val elementTypedOpt: Option[SAST.Typed],
                                 val posOpt: Option[Position]) extends Info

  @datatype class EnumElement(val owner: ISZ[String],
                              val id: String,
                              val typedOpt: Option[Typed],
                              val resOpt: Some[ResolvedInfo],
                              val posOpt: Option[Position]) extends Info {
    @pure override def name: ISZ[String] = {
      return owner :+ id
    }
  }

  @datatype class AttributeDefinition(val owner: ISZ[String],
                                      val name: ISZ[String],
                                      val isInPackage: B,
                                      val typedOpt: Option[SAST.Typed],
                                      val resOpt: Option[SAST.ResolvedInfo],
                                      val scope: Scope,
                                      val ast: SAST.SysmlAst.AttributeDefinition) extends Info {

    @strictpure override def posOpt: Option[Position] = ast.posOpt

  }


  @datatype trait UsageInfo extends Info {
    def owner: ISZ[String]
    def id: String
    def ast: SAST.SysmlAst.UsageMember

    @pure override def typedOpt: Option[Typed] = {
      return ast.commonUsageElements.attr.typedOpt
    }

    @pure def resOpt: Option[SAST.ResolvedInfo] = {
      return ast.commonUsageElements.attr.resOpt
    }
  }

  @datatype class AttributeUsage(val owner: ISZ[String],
                                 val id: String,
                                 val hasId: B,
                                 val scope: Scope,
                                 val ast: SAST.SysmlAst.AttributeUsage) extends UsageInfo {

    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }
  }

  @datatype class ItemUsage(val owner: ISZ[String],
                            val id: String,
                            val scope: Scope,
                            val ast: SAST.SysmlAst.ItemUsage) extends UsageInfo {
    @strictpure override def typedOpt: Option[Typed] = ast.commonUsageElements.attr.typedOpt

    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }

    //@pure def resOpt: Option[SAST.ResolvedInfo] = {
    //  return ast.commonUsageElements.attr.resOpt
    //}
  }

  @datatype class PartUsage(val owner: ISZ[String],
                            val id: String,
                            val hasId: B,
                            val scope: Scope,
                            val ast: SAST.SysmlAst.PartUsage) extends UsageInfo {
    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }

    //@pure def resOpt: Option[SAST.ResolvedInfo] = {
    //  return ast.commonUsageElements.attr.resOpt
    //}
  }

  @datatype class PortUsage(val owner: ISZ[String],
                            val id: String,
                            val scope: Scope,
                            val ast: SAST.SysmlAst.PortUsage) extends UsageInfo {
    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }

    //@pure def resOpt: Option[SAST.ResolvedInfo] = {
    //  return ast.commonUsageElements.attr.resOpt
    //}
  }

  @datatype class AllocationUsage(val owner: ISZ[String],
                                  val id: String,
                                  val scope: Scope,
                                  val ast: SAST.SysmlAst.AllocationUsage,

                                  // srcName/dstName: the path of part usage ids from the part
                                  // definition owning the allocation to the allocated part usage
                                  // (e.g. ["software", "vm"] for 'allocate software.vm to cpu');
                                  // empty until the type checker resolves the allocation ends
                                  val srcName: ISZ[String],
                                  val srcAst: Option[SAST.SysmlAst.PartUsage],

                                  val dstName: ISZ[String],
                                  val dstAst: Option[SAST.SysmlAst.PartUsage]) extends UsageInfo {
    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }

    //@pure def resOpt: Option[SAST.ResolvedInfo] = {
    //  return ast.commonUsageElements.attr.resOpt
    //}
  }

  @datatype class ConnectionUsage(val owner: ISZ[String],
                                  val id: String,
                                  val scope: Scope,
                                  val ast: SAST.SysmlAst.ConnectionUsage,

                                  val srcAst: Option[SAST.SysmlAst.PortUsage],
                                  val dstAst: Option[SAST.SysmlAst.PortUsage]) extends UsageInfo {
    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }

    //@pure def resOpt: Option[SAST.ResolvedInfo] = {
    //  return ast.commonUsageElements.attr.resOpt
    //}
  }

  @datatype class ReferenceUsage(val owner: ISZ[String],
                                 val id: String,
                                 val scope: Scope,
                                 val ast: SAST.SysmlAst.ReferenceUsage) extends UsageInfo {
    @strictpure def posOpt: Option[Position] = ast.commonUsageElements.attr.posOpt

    @pure def name: ISZ[String] = {
      return owner :+ id
    }

    //@pure def resOpt: Option[SAST.ResolvedInfo] = {
    //  return ast.commonUsageElements.attr.resOpt
    //}
  }
}

@datatype trait TypeInfo {

  @pure def name: ISZ[String]

  @pure def posOpt: Option[Position]

  @pure def tpe: Typed
}

@datatype trait DelineableTypeInfo extends TypeInfo {
  def outlined: B
}

object TypeInfo {

  @sig trait DefinitionTypeInfo extends DelineableTypeInfo {
    def members: TypeInfo.Members

    def typedOpt: Option[SAST.Typed]
  }

  @datatype class EnumDefinition(val owner: ISZ[String],
                                 val outlined: B,
                                 val ancestors: ISZ[SAST.Typed.Name],
                                 val elements: Map[String, SAST.ResolvedInfo],
                                 val posOpt: Option[Position]) extends TypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner// :+ Info.EnumDefinition.elementTypeSuffix
    }

    @strictpure override def tpe: SAST.Typed = typedOpt.get
  }

  @datatype class Package(val id: ISZ[String],
                          val outlined: B,
                          val typeChecked: B,
                          val members: TypeInfo.Members,
                          val scope: Scope.Global,
                          val ast: SAST.SysmlAst.Package
                         ) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @strictpure override def tpe: Typed = typedOpt.get

    @pure override def name: ISZ[String] = {
      return id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }
  }

  @datatype class PartDefinition(val owner: ISZ[String],
                                 val id: String,
                                 val outlined: B,
                                 val typeChecked: B,
                                 val ancestors: ISZ[SAST.Typed.Name],
                                 val members: TypeInfo.Members,
                                 val scope: Scope.Global,
                                 val ast: SAST.SysmlAst.PartDefinition) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }

    @strictpure override def tpe: Typed = typedOpt.get

    @memoize def parents: ISZ[SAST.Typed.Name] = {
      var r = ISZ[SAST.Typed.Name]()
      for (p <- ast.parents) {
        r = r :+ SAST.Typed.Name(ids = Util.ids2string(p.name.ids))
      }
      return r
    }
  }

  @datatype class PortDefinition(val owner: ISZ[String],
                                 val id: String,
                                 val outlined: B,
                                 val typeChecked: B,
                                 val ancestors: ISZ[SAST.Typed.Name],
                                 val members: TypeInfo.Members,
                                 val scope: Scope.Global,
                                 val ast: SAST.SysmlAst.PortDefinition) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }

    @strictpure override def tpe: Typed = typedOpt.get
  }

  @datatype class InterfaceDefinition(val owner: ISZ[String],
                                      val id: String,
                                      val outlined: B,
                                      val typeChecked: B,
                                      val ancestors: ISZ[SAST.Typed.Name],
                                      val members: TypeInfo.Members,
                                      val scope: Scope.Global,
                                      val ast: SAST.SysmlAst.InterfaceDefinition) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }

    @strictpure override def tpe: Typed = typedOpt.get
  }

  @datatype class ConnectionDefinition(val owner: ISZ[String],
                                       val id: String,
                                       val outlined: B,
                                       val typeChecked: B,
                                       val ancestors: ISZ[SAST.Typed.Name],
                                       val members: TypeInfo.Members,
                                       val scope: Scope.Global,
                                       val ast: SAST.SysmlAst.ConnectionDefinition) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }

    @strictpure override def tpe: Typed = typedOpt.get
  }

  @datatype class AttributeDefinition(val owner: ISZ[String],
                                      val id: String,
                                      val outlined: B,
                                      val typeChecked: B,
                                      val ancestors: ISZ[SAST.Typed.Name],
                                      val members: TypeInfo.Members,
                                      val scope: Scope.Global,
                                      val ast: SAST.SysmlAst.AttributeDefinition) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }

    @strictpure override def tpe: Typed = typedOpt.get

    @pure def typeRes(id: String): (Option[SAST.Typed], Option[SAST.ResolvedInfo]) = {

      members.attributeUsages.get(id) match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }
      members.allocationUsages.get(id)match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }
      members.connectionUsages.get(id)match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }
      members.itemUsages.get(id)match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }
      members.partUsages.get(id) match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }
      members.portUsages.get(id)match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }
      members.referenceUsages.get(id)match {
        case Some(x) => return (x.typedOpt, x.resOpt)
        case _ =>
      }

      return (None(), None())
    }
  }

  @datatype class AllocationDefinition(val owner: ISZ[String],
                                       val id: String,
                                       val outlined: B,
                                       val typeChecked: B,
                                       val ancestors: ISZ[SAST.Typed.Name],
                                       val members: TypeInfo.Members,
                                       val scope: Scope.Global,
                                       val ast: SAST.SysmlAst.AllocationDefinition) extends DefinitionTypeInfo {

    val typedOpt: Option[SAST.Typed] = Some(SAST.Typed.Name(name))

    @pure override def name: ISZ[String] = {
      return owner :+ id
    }

    @pure override def posOpt: Option[Position] = {
      return ast.attr.posOpt
    }

    @strictpure override def tpe: Typed = typedOpt.get
  }

  object Members {
    @strictpure def empty: Members = Members(HashSMap.empty, HashSMap.empty, HashSMap.empty, HashSMap.empty, HashSMap.empty, HashSMap.empty, HashSMap.empty, ISZ(), ISZ())
  }

  @datatype class Members(val allocationUsages: HashSMap[String, Info.AllocationUsage],
                          val attributeUsages: HashSMap[String, Info.AttributeUsage],
                          //val attributeUsagesIdLess: ISZ[Info.AttributeUsage],
                          val connectionUsages: HashSMap[String, Info.ConnectionUsage],
                          val itemUsages: HashSMap[String, Info.ItemUsage],
                          val partUsages: HashSMap[String, Info.PartUsage],
                          val portUsages: HashSMap[String, Info.PortUsage],
                          val referenceUsages: HashSMap[String, Info.ReferenceUsage],

                          val refinedUsages: ISZ[Info.UsageInfo],

                          // usages without a name, which SysML allows (e.g. `:> value : ScalarValues::Boolean;`
                          // in the AADL working group's Base_Types): members with no name to look them up by,
                          // typed like named ones and inherited; currently reference usages (their id is "")
                          val unnamedUsages: ISZ[Info.UsageInfo]
                         ) {
    @strictpure def isEmpty: B =
      allocationUsages.isEmpty &&
        attributeUsages.isEmpty &&
        //attributeUsagesIdLess.isEmpty &&
        connectionUsages.isEmpty &&
        itemUsages.isEmpty &&
        partUsages.isEmpty &&
        portUsages.isEmpty &&
        referenceUsages.isEmpty &&
        refinedUsages.isEmpty &&
        unnamedUsages.isEmpty

    @strictpure def nonEmpty: B = !isEmpty
  }
}