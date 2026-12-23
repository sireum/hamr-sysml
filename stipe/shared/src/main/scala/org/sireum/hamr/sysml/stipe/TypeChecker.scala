// #Sireum
package org.sireum.hamr.sysml.stipe

import org.sireum._
import org.sireum.hamr.ir.SysmlAst.{BinaryConnectorPart, OccurrenceBasicUsagePrefix, RedefinitionsSpecialization, SubsettingsSpecialization, TypingsSpecialization}
import org.sireum.hamr.ir.{GclBodyMethod, GclLib, GclMethod, GclSpecMethod, GclStateVar, GclSubclause, ResolvedAttr, ResolvedInfo, SysmlAst, Typed}
import org.sireum.hamr.{ir => SAST}
import org.sireum.hamr.sysml.symbol.Resolver.{NameMap, QName, resolverKind}
import org.sireum.hamr.sysml.symbol.{Info, Lookup, LookupKind, Scope, TypeInfo, Util}
import org.sireum.lang.ast.Exp
import org.sireum.lang.{ast => AST}
import org.sireum.message.{Message, Position, Reporter}
import TypeChecker._
import org.sireum.hamr.sysml.parser.UIF

object TypeChecker {

  val typeCheckerKind: String = "Type Checker"

  def checkDefinitions(par: Z, th: TypeHierarchy, reporter: Reporter): TypeHierarchy = {
    var jobs = ISZ[() => (TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure) @pure]()

    var initTh = th
    var initMessages = ISZ[Message]()

    // Resolve usages at the package level.
    // Multiple passes are needed because package-level attribute usages may
    // reference members of other packages that haven't been processed yet
    // (e.g., Isolette_Properties uses HAMR_Time_Units::ms as a unit expression).
    // Re-check packages until no further progress is made.
    // Only keep messages from the final pass since earlier passes may have
    // false errors due to incomplete cross-package resolution.
    val maxPackagePasses: Z = 10
    var packagePass: Z = 0
    var packagePassChanged = T
    while (packagePassChanged && packagePass < maxPackagePasses) {
      packagePass = packagePass + 1
      val prevTh = initTh
      initMessages = ISZ()
      for (info <- initTh.typeMap.values) {
        info match {
          case info: TypeInfo.Package if (info.members.nonEmpty) =>
            val x = TypeChecker(initTh, info.name).checkPackage(info)(initTh)
            initMessages = initMessages ++ x._2
            initTh = x._1
          case _ =>
        }
      }
      packagePassChanged = initTh != prevTh
    }

    for (info <- th.typeMap.values) {
      info match {
        //case info: TypeInfo.Package if (info.members.nonEmpty) =>
        //  jobs = jobs :+ (() => TypeChecker(th, info.name).checkPackage(info))
        case info: TypeInfo.AllocationDefinition =>
          jobs = jobs :+ (() => TypeChecker(initTh, info.name).checkAllocationDefinition(info))
        case info: TypeInfo.AttributeDefinition =>
          jobs = jobs :+ (() => TypeChecker(initTh, info.name).checkAttributeDefinition(info))
        case info: TypeInfo.ConnectionDefinition =>
          jobs = jobs :+ (() => TypeChecker(initTh, info.name).checkConnectionDefinition(info))
        case info: TypeInfo.PartDefinition =>
          jobs = jobs :+ (() => TypeChecker(initTh, info.name).checkPartDefinition(info))
        case info: TypeInfo.PortDefinition =>
          jobs = jobs :+ (() => TypeChecker(initTh, info.name).checkPortDefinition(info))
        case _ =>
      }
    }

    val p = ops.ISZOps(jobs).parMapFoldLeftCores(
      (f: () => (TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure) @pure) => f(), TypeHierarchy.combine _, (initTh, initMessages), par)
    var r = p._1

    reporter.reports(p._2)
    return r
  }

  def resolveMethod(m: GclMethod, scope: Scope, typeHierarchy: TypeHierarchy, reporter: Reporter): GclMethod = {
    var params: ISZ[AST.Param] = ISZ()

    def resolveType(t: AST.Type): Option[AST.Type] = {
      t match {
        case t: AST.Type.Named =>
          scope.resolveType(typeHierarchy, Util.slangIds2string(t.name.ids)) match {
            case Some(ti: TypeInfo.PartDefinition) =>
              val name = AST.Name(
                ids = for (id <- ti.name) yield AST.Id(id, AST.Attr(ti.posOpt)),
                attr = AST.Attr(ti.posOpt)
              )
              val typedName = AST.Typed.Name(ti.name, AST.Typed.noRType, ISZ())
              val typedAttr = AST.TypedAttr(ti.posOpt, Some(typedName))
              val named = AST.Type.Named(name, AST.Typed.noRType, ISZ(), typedAttr)

              return Some(named)

            case Some(e: TypeInfo.EnumDefinition) =>
              val name = AST.Name(
                ids = for (id <- e.name) yield AST.Id(id, AST.Attr(e.posOpt)),
                attr = AST.Attr(e.posOpt)
              )
              val typedName = AST.Typed.Name(e.name, AST.Typed.noRType, ISZ())
              val typedAttr = AST.TypedAttr(t.posOpt, Some(typedName))
              val named = AST.Type.Named(name, AST.Typed.noRType, ISZ(), typedAttr)

              return Some(named)
            case _ =>
              reportError(t.posOpt, s"Unable to resolve type: ${t.string}", reporter)
              return None()
          }
        case _ =>
          return None()
      }
    }

    for(p <- m.sig.params) {
      resolveType(p.tipe) match {
        case Some(t) => params = params :+ p(tipe = t)
        case _ =>
          reportError(p.id.attr.posOpt, "Could not resolve the parameter type", reporter)
          params = params :+ p
      }
    }

    val returnType: AST.Type = resolveType(m.sig.returnType) match {
      case Some(rt) => rt
      case _ =>
        reportError(m.sig.returnType.posOpt, s"Could not resolve methods return type: ${m.sig.returnType.string}", reporter)
        m.sig.returnType
    }

    m match {
      case g: GclSpecMethod => return g(method = g.method(sig = g.method.sig(params = params, returnType = returnType)))
      case g: GclBodyMethod => return g(method = g.method(sig = g.method.sig(params = params, returnType = returnType)))
    }
  }

  def reportWarnCond(cond: B, posOpt: Option[Position], message: String, reporter: Reporter): Unit = {
    if (!cond) {
      reportWarn(posOpt, message, reporter)
    }
  }

  def reportWarn(posOpt: Option[Position], message: String, reporter: Reporter): Unit = {
    reporter.warn(posOpt, typeCheckerKind, s"TypeChecker Warning: $message")
  }

  def reportErrorCond(cond: B, posOpt: Option[Position], message: String, reporter: Reporter): Unit = {
    if (!cond) {
      reportError(posOpt, message, reporter)
    }
  }

  def reportError(posOpt: Option[Position], message: String, reporter: Reporter): Unit = {
    reporter.error(posOpt, typeCheckerKind, s"TypeChecker Error: $message")
  }

  val asInstanceOfResOpt: Option[SAST.ResolvedInfo] = Some(
    SAST.ResolvedInfo.BuiltIn(qname = ISZ(), kind = SAST.ResolvedInfo.BuiltIn.Kind.AsInstanceOf)
  )
}

@datatype class TypeChecker(val typeHierarchy: TypeHierarchy,
                            val context: QName) {

  def checkPackage(info: TypeInfo.Package): TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure = {
    assert(info.outlined, st"${(info.name, "::")} is not outline".render)
    val reporter = Reporter.create

    // Create a fresh Scope.Global so its @memoize resolveNameMemoized cache
    // is empty. The multi-pass loop in checkDefinitions reuses the same
    // TypeInfo.Package across passes; reusing its scope would return stale
    // cached results from earlier passes when th had fewer typed entries
    // (resolveNameMemoized uses @hidden th, so the cache is keyed only on name).
    val freshGlobalScope = Scope.Global(info.scope.packageName, info.scope.imports, info.scope.enclosingName)
    var scope = Scope.Local.create(freshGlobalScope)
    scope = addMembersToScope(info.members, scope)

    val usages: ISZ[SAST.SysmlAst.DefinitionBodyItem] =
      for(u <- info.ast.packageElements.filter(p => p.isInstanceOf[SysmlAst.UsageElement])) yield u.asInstanceOf[SysmlAst.DefinitionBodyItem]

    val newBodyItems = checkBodyItems(ISZ(scope), usages, reporter)

    val newMembers = updateMembers(newBodyItems, info.members, reporter)

    val x: ISZ[SysmlAst.PackageBodyElement] = for(u <- newBodyItems) yield u.asInstanceOf[SysmlAst.PackageBodyElement]
    val nonUsages: ISZ[SAST.SysmlAst.PackageBodyElement] =
      info.ast.packageElements.filter(p => !p.isInstanceOf[SysmlAst.UsageElement])

    val newInfo = info(
      typeChecked = T,
      ast = info.ast(packageElements = nonUsages ++ x),
      members = newMembers
    )

    var nameMap = typeHierarchy.nameMap
    for (m <- newMembers.attributeUsages.entries) {
      typeHierarchy.nameMap.get(m._2.name) match {
        case Some(au: Info.AttributeUsage) =>
          nameMap = nameMap + m._2.name ~> au(ast = m._2.ast)
        case _ =>
      }
    }

    return (th: TypeHierarchy) => (th(nameMap = nameMap, typeMap = th.typeMap + info.name ~> newInfo), reporter.messages)
  }

  def checkAllocationDefinition(info: TypeInfo.AllocationDefinition): TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure = {
    assert(info.outlined, st"${(info.name, "::")} is not outline".render)
    val reporter = Reporter.create

    var scope = Scope.Local.create(info.scope)
    scope = addMembersToScope(info.members, scope)

    val newBodyItems = checkBodyItems(ISZ(scope), info.ast.bodyItems, reporter)

    val newMembers = updateMembers(newBodyItems, info.members, reporter)

    val newInfo = info(
      typeChecked = T,
      ast = info.ast(bodyItems = newBodyItems),
      members = newMembers
    )
    return (th: TypeHierarchy) => (th(typeMap = th.typeMap + info.name ~> newInfo), reporter.messages)
  }

  def checkAttributeDefinition(info: TypeInfo.AttributeDefinition): TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure = {
    val reporter = Reporter.create

    var scope = Scope.Local.create(info.scope)
    scope = addMembersToScope(info.members, scope)

    val newBodyItems = checkBodyItems(ISZ(scope), info.ast.bodyItems, reporter)

    val newMembers = updateMembers(newBodyItems, info.members, reporter)

    val newInfo = info(
      typeChecked = T,
      ast = info.ast(bodyItems = newBodyItems),
      members = newMembers
    )

    return (th: TypeHierarchy) => (th(typeMap = th.typeMap + info.name ~> newInfo), reporter.messages)
  }

  def checkConnectionDefinition(info: TypeInfo.ConnectionDefinition): TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure = {
    assert(info.outlined, st"${(info.name, "::")} is not outline".render)
    val reporter = Reporter.create

    var scope = Scope.Local.create(info.scope)
    scope = addMembersToScope(info.members, scope)

    val newBodyItems = checkBodyItems(ISZ(scope), info.ast.bodyItems, reporter)

    val newMembers = updateMembers(newBodyItems, info.members, reporter)

    val newInfo = info(
      typeChecked = T,
      ast = info.ast(bodyItems = newBodyItems),
      members = newMembers
    )
    return (th: TypeHierarchy) => (th(typeMap = th.typeMap + info.name ~> newInfo), reporter.messages)
  }

  def checkPartDefinition(info: TypeInfo.PartDefinition): TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure = {
    assert(info.outlined, st"${(info.name, "::")} is not outline".render)
    val reporter = Reporter.create

    var scope = Scope.Local.create(info.scope)
    scope = addMembersToScope(info.members, scope)

    val inheritedAllocationUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for (p <- info.members.allocationUsages.values) yield p.ast)
    val inheritedAttributesUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for (p <- info.members.attributeUsages.values) yield p.ast)
    val inheritedConnectionUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for (p <- info.members.connectionUsages.values) yield p.ast)
    val inheritedItemUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for (p <- info.members.itemUsages.values) yield p.ast)
    val inheritedPartUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for (p <- info.members.partUsages.values) yield p.ast)
    val inheritedPortsUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for(p <- info.members.portUsages.values) yield p.ast)
    val inheritedReferencesUsages: ISZ[SysmlAst.DefinitionBodyItem] = (for (p <- info.members.referenceUsages.values) yield p.ast)

    val memberItems =
      inheritedAllocationUsages ++
        inheritedAttributesUsages ++
        inheritedConnectionUsages ++
        inheritedItemUsages ++
        inheritedPartUsages ++
        inheritedPortsUsages ++
        inheritedReferencesUsages

    // see tipe.TypeChecker.checkAdt ... val newStmts = checkStmts(...)
    val newMemberASTs = checkBodyItems(ISZ(scope), memberItems, reporter)
    // update original members
    var newMembers = updateMembers(newMemberASTs, info.members, reporter)

    // process gumbo annotations
    val gumboAnnotationASTs = info.ast.bodyItems.filter(p => p.isInstanceOf[SysmlAst.GumboAnnotation])
    val gumboAnnotationASTsUpdated = checkBodyItems(ISZ(scope), gumboAnnotationASTs, reporter)
    newMembers = updateMembers(gumboAnnotationASTs, newMembers, reporter)

    // type check any inherited refined usages and replace inherited members with
    // the refined version
    val inheritedRefinedASTs: ISZ[SysmlAst.DefinitionBodyItem] = (for(a <- info.members.refinedUsages) yield a.ast)
    val inheritedRefinedASTsUpdated: ISZ[SysmlAst.UsageMember] = checkBodyItems(ISZ(scope), inheritedRefinedASTs, reporter).asInstanceOf[ISZ[SysmlAst.UsageMember]]
    for (a <- inheritedRefinedASTsUpdated) {
      assert (a.commonUsageElements.identification.isEmpty)
      a.commonUsageElements.attr.resOpt match {
        case Some(i: ResolvedInfo.AttributeUsage) =>
          val ast = a.asInstanceOf[SysmlAst.AttributeUsage]
          newMembers = newMembers(attributeUsages = newMembers.attributeUsages + i.name ~>
            Info.AttributeUsage(owner = i.owner, id = i.name, hasId = T, scope = scope, ast = ast))
        case Some(i: ResolvedInfo.PartUsage) =>
          val ast = a.asInstanceOf[SysmlAst.PartUsage]
          newMembers = newMembers(partUsages = newMembers.partUsages + i.name ~>
            Info.PartUsage(owner = i.owner, id = i.name, hasId = T, scope = scope, ast = ast))
        case x =>
          //halt(s"Need to handle refined resolution for ${a}")
      }
    }

    val updatedASTs = newMemberASTs ++ gumboAnnotationASTsUpdated ++ inheritedRefinedASTsUpdated.asInstanceOf[ISZ[SysmlAst.DefinitionBodyItem]]

    // remove the old unresolved refined usages
    //newMembers = newMembers(attributeUsagesIdLess = ISZ())
    newMembers = newMembers(refinedUsages = ISZ())

    val allocationUsages: HashSMap[String, Info.AllocationUsage] = {
      var cus = newMembers.allocationUsages
      for (e <- newMembers.allocationUsages.entries) {
        val cu: Info.AllocationUsage = e._2
        cu.ast.connectorPart match {
          case Some(b @ SysmlAst.BinaryConnectorPart(src, dst)) =>
            // Resolves an allocation end, which may be a path through nested part usages
            // (e.g. 'software.vm'), to the part usage it names and the path of part usage
            // ids leading to it from this part definition
            def resolvePart(connEnd: SysmlAst.ConnectorEnd): Option[(ISZ[String], Info.PartUsage)] = {
              var ids = ISZ[String]()
              for (n <- connEnd.reference; id <- n.ids) {
                ids = ids :+ id.value
              }
              val pathString = st"${(ids, ".")}".render
              if (ids.isEmpty) {
                TypeChecker.reportError(connEnd.resOpt.posOpt, "Allocation end does not name a part usage", reporter)
                return None()
              }
              var parts: HashSMap[String, Info.PartUsage] = newMembers.partUsages
              var i: Z = 0
              while (i < ids.size) {
                parts.get(ids(i)) match {
                  case Some(p) =>
                    if (i == ids.lastIndex) {
                      return Some((ids, p))
                    }
                    p.typedOpt match {
                      case Some(typedName: Typed.Name) =>
                        typeHierarchy.typeMap.get(typedName.ids) match {
                          case Some(td: TypeInfo.PartDefinition) =>
                            parts = td.members.partUsages
                          case _ =>
                            TypeChecker.reportError(connEnd.resOpt.posOpt, s"'${ids(i)}' in '$pathString' is not typed by a part definition", reporter)
                            return None()
                        }
                      case _ =>
                        TypeChecker.reportError(connEnd.resOpt.posOpt, s"Could not resolve the type of '${ids(i)}' in '$pathString'", reporter)
                        return None()
                    }
                  case _ =>
                    TypeChecker.reportError(connEnd.resOpt.posOpt, s"'${ids(i)}' in '$pathString' is not a valid part usage", reporter)
                    return None()
                }
                i = i + 1
              }
              return None()
            }
            (resolvePart(src), resolvePart(dst)) match {
              case (Some((srcPath, srcInfo)), Some((dstPath, dstInfo))) =>
                cus = cus + e._1 ~> cu(
                  srcName = srcPath,
                  srcAst = Some(srcInfo.ast),
                  dstName = dstPath,
                  dstAst = Some(dstInfo.ast)
                )
              case _ =>
            }
          case _ =>
        }
      }
      cus
    }

    // resolve the connection ends
    val connectionsUsages: HashSMap[String, Info.ConnectionUsage] = {
      var cus = newMembers.connectionUsages
      for (e <-newMembers.connectionUsages.entries) {
        val cu: Info.ConnectionUsage = e._2
        cu.ast.connectorPart match {
          case Some(b @ SysmlAst.BinaryConnectorPart(src, dst)) =>

            def resolvePort(connEnd: SysmlAst.ConnectorEnd): Option[Info.PortUsage] = {
              assert(connEnd.reference.size >= 1)
              val srcPortId = connEnd.reference(connEnd.reference.lastIndex)

              val ports: HashSMap[String, Info.PortUsage] =
                if (connEnd.reference.size == 2) {
                  val receiver = connEnd.reference(0)
                  assert(receiver.ids.size == 1)
                  scope.resolveName(typeHierarchy, Util.ids2string(receiver.ids)) match {
                    case Some(ipu: Info.PartUsage) =>
                      val typedName = ipu.typedOpt.get.asInstanceOf[Typed.Name]
                      typeHierarchy.typeMap.get(typedName.ids) match {
                        case Some(td: TypeInfo.PartDefinition) =>
                          td.members.portUsages
                        case _ =>
                          halt("Infeasible")
                      }
                    case x =>
                      TypeChecker.reportError(receiver.posOpt, "Could not resolve the receiver's type", reporter)
                      return None()
                  }
                } else if (connEnd.reference.size == 1) {
                  newMembers.portUsages
                } else {
                  TypeChecker.reportError(connEnd.resOpt.posOpt, "Tunneled connections are not possible in AADL so they are currently unsupported", reporter)
                  HashSMap.empty
                }

              val portId = srcPortId.ids(srcPortId.ids.lastIndex).value
              ports.get(portId) match {
                case Some(p) => return Some(p)
                case _ =>
                  TypeChecker.reportError(connEnd.resOpt.posOpt, s"'$portId' is not a valid port usage", reporter)
                  return None()
              }
            }

            (resolvePort(src), resolvePort(dst)) match {
              case (Some(srcInfo), Some(dstInfo)) =>
                cus = cus + e._1 ~> cu(
                  srcAst = Some(srcInfo.ast),
                  dstAst = Some(dstInfo.ast))
              case _ =>
            }


          case _ =>
        }
      }
      cus
    }

    val xm = newMembers(
      allocationUsages = allocationUsages,
      connectionUsages = connectionsUsages)

    val newInfo = info(
      typeChecked = T,
      ast = info.ast(bodyItems = updatedASTs),
      members = xm
    )
    return (th: TypeHierarchy) => (th(typeMap = th.typeMap + info.name ~> newInfo), reporter.messages)
  }

  def checkPortDefinition(info: TypeInfo.PortDefinition): TypeHierarchy => (TypeHierarchy, ISZ[Message]) @pure = {
    assert(info.outlined, st"${(info.name, "::")} is not outline".render)
    val reporter = Reporter.create

    var scope = Scope.Local.create(info.scope)
    scope = addMembersToScope(info.members, scope)

    val newBodyItems = checkBodyItems(scopes = ISZ(scope), bodyItems = info.ast.bodyItems, reporter = reporter)

    val newMembers = updateMembers(newBodyItems, info.members, reporter)

    val newInfo = info(
      typeChecked = T,
      ast = info.ast(bodyItems = newBodyItems),
      members = newMembers
    )
    return (th: TypeHierarchy) => (th(typeMap = th.typeMap + info.name ~> newInfo), reporter.messages)
  }

  def addMembersToScope(members: TypeInfo.Members, scope: Scope.Local): Scope.Local = {
    var nameMap = HashMap.empty[String, Info]

    def add(map: HashSMap[String, Info]): Unit = {
      for (e <- map.entries) {
        nameMap = nameMap + e
      }
    }

    add(members.allocationUsages.asInstanceOf[HashSMap[String, Info]])
    add(members.attributeUsages.asInstanceOf[HashSMap[String, Info]])
    add(members.connectionUsages.asInstanceOf[HashSMap[String, Info]])
    add(members.itemUsages.asInstanceOf[HashSMap[String, Info]])
    add(members.partUsages.asInstanceOf[HashSMap[String, Info]])
    add(members.portUsages.asInstanceOf[HashSMap[String, Info]])
    add(members.referenceUsages.asInstanceOf[HashSMap[String, Info]])

    return scope(nameMap = scope.nameMap ++ nameMap.entries)
  }

  def updateMembers(newBodyItems: ISZ[SAST.SysmlAst.DefinitionBodyItem], origMembers: TypeInfo.Members, reporter: Reporter): TypeInfo.Members = {

    var allocationUsages: HashSMap[String, Info.AllocationUsage] = origMembers.allocationUsages
    var attributeUsages: HashSMap[String, Info.AttributeUsage] = origMembers.attributeUsages
    //val attributeUsagesIdLess: ISZ[Info.AttributeUsage]= origMembers.attributeUsagesIdLess
    var connectionUsages: HashSMap[String, Info.ConnectionUsage] = origMembers.connectionUsages
    var itemUsages: HashSMap[String, Info.ItemUsage] = origMembers.itemUsages
    var partUsages: HashSMap[String, Info.PartUsage] = origMembers.partUsages
    var portUsages: HashSMap[String, Info.PortUsage] = origMembers.portUsages
    var referenceUsages: HashSMap[String, Info.ReferenceUsage] = origMembers.referenceUsages

    val refinedUsages: ISZ[Info.UsageInfo] = origMembers.refinedUsages

    // (unnamed usages are kept as the outliner typed them)
    val unnamedUsages: ISZ[Info.UsageInfo] = origMembers.unnamedUsages

    for (bi <- newBodyItems) {
      bi match {
        case nast: SAST.SysmlAst.AllocationUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.allocationUsages.get(id.get).get
          allocationUsages = allocationUsages + id.get ~> bInfo(ast = nast)

        case nast: SAST.SysmlAst.AttributeUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.attributeUsages.get(id.get).get
          attributeUsages = attributeUsages + id.get ~> bInfo(ast = nast)

        case nast: SAST.SysmlAst.ConnectionUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.connectionUsages.get(id.get).get
          connectionUsages = connectionUsages + id.get ~> bInfo(ast = nast)

        case nast: SAST.SysmlAst.ItemUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.itemUsages.get(id.get).get
          itemUsages = itemUsages + id.get ~> bInfo(ast = nast)

        case nast: SAST.SysmlAst.PartUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.partUsages.get(id.get).get
          partUsages = partUsages + id.get ~> bInfo(ast = nast)

        case nast: SAST.SysmlAst.PortUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.portUsages.get(id.get).get
          portUsages = portUsages + id.get ~> bInfo(ast = nast)

        case nast: SAST.SysmlAst.ReferenceUsage if nast.commonUsageElements.identification.nonEmpty =>
          val (id, posOpt) = Util.getId(nast.commonUsageElements.identification, nast.commonUsageElements.specializations, nast.posOpt, TypeChecker.typeCheckerKind, reporter)
          val bInfo = origMembers.referenceUsages.get(id.get).get
          referenceUsages = referenceUsages + id.get ~> bInfo(ast = nast)

        case x: SAST.SysmlAst.UsageElement if x.commonUsageElements.identification.nonEmpty =>
          TypeChecker.reportError(x.posOpt, s"Need to handle : $x", reporter)

        case _ =>

      }
    }
    return TypeInfo.Members(
      allocationUsages = allocationUsages,
      attributeUsages = attributeUsages,
      //attributeUsagesIdLess = attributeUsagesIdLess,
      connectionUsages = connectionUsages,
      itemUsages = itemUsages,
      partUsages = partUsages,
      portUsages = portUsages,
      referenceUsages = referenceUsages,

      refinedUsages = refinedUsages,
      unnamedUsages = unnamedUsages
    )
  }

  // see TypeChecker.checkStmts
  def checkBodyItems(scopes: ISZ[Scope.Local], bodyItems: ISZ[SAST.SysmlAst.DefinitionBodyItem], reporter: Reporter): ISZ[SAST.SysmlAst.DefinitionBodyItem] = {
    var newBodyItems = ISZ[SAST.SysmlAst.DefinitionBodyItem]()

    def checkBodyItemH(i: Z): SAST.SysmlAst.DefinitionBodyItem = {
      val scope: Scope.Local = if (scopes.size == 1) scopes(0) else scopes(i)
      return checkBodyItem(scope, bodyItems(i), reporter)
    }

    val size = bodyItems.size
    for (i <- 0 until size ) {
      newBodyItems = newBodyItems :+ checkBodyItemH(i)
    }

    if (reporter.hasError) {
      return newBodyItems ++ ops.ISZOps(bodyItems).slice(newBodyItems.size, bodyItems.size)
    }

    return newBodyItems
  }

  def checkBodyItem(scope: Scope.Local, item: SysmlAst.DefinitionBodyItem, reporter: Reporter): SysmlAst.DefinitionBodyItem = {

    def update(u: SysmlAst.CommonUsageElements): SysmlAst.CommonUsageElements = {

      Util.getId(u.identification, u.specializations, u.attr.posOpt, TypeChecker.typeCheckerKind, reporter) match {
        case (Some(id), posOpt) =>
          var ru = u
          val resOpt: Option[SAST.ResolvedInfo] = scope.resolveName(typeHierarchy, ISZ(id)) match {
            case Some(info: Info.UsageInfo) =>
              if (u.identification.isEmpty) {
                assert (u.specializations.nonEmpty, "expecting a redefinition")
                assert (u.attr.resOpt.isEmpty, s"how did this get resolved: ${u.attr.resOpt.get.qname}")

                val tipeOpt: Option[SAST.Type] = {
                  u.specializations match {
                    case ISZ(r: RedefinitionsSpecialization) =>
                      // usage has the type of the usage it's redefining
                      info.ast.commonUsageElements.tipeOpt

                    case ISZ(r: SubsettingsSpecialization) =>
                      // usage has the type of the usage it's subsetting
                      info.ast.commonUsageElements.tipeOpt

                    case ISZ(_, ts:TypingsSpecialization) =>
                      ts.names match {
                        case ISZ(redefinedTypeName) =>
                          scope.resolveName(typeHierarchy, ISZ(id)) match {
                            case Some(parentUsage : Info.UsageInfo) =>
                              scope.resolveType(typeHierarchy, Util.ids2string(redefinedTypeName.ids)) match {
                                case Some(redefiningType) =>
                                  parentUsage.ast.commonUsageElements.attr.typedOpt match {
                                    case Some(t2) =>
                                      if (!typeHierarchy.isSubType(redefiningType.tpe, t2)) {
                                        TypeChecker.reportError(redefinedTypeName.posOpt, s"${redefiningType.tpe} is not a subtype of $t2", reporter)
                                        None()
                                      } else {
                                        Some(SAST.Type.Named(
                                          name = redefinedTypeName,
                                          typeArgs = ISZ(),
                                          attr = SAST.TypedAttr(
                                            posOpt = redefinedTypeName.posOpt,
                                            typedOpt = Some(redefiningType.tpe))))
                                      }
                                    case _ =>
                                      halt("Infeasible: parent usages must have been typed by now")
                                  }
                                case _ =>
                                  TypeChecker.reportError(redefinedTypeName.posOpt, st"Could not resolve type name '${(Util.ids2string(redefinedTypeName.ids), "::")}''".render, reporter)
                                  None()
                              }
                            case _ =>
                              TypeChecker.reportError(redefinedTypeName.posOpt, st"Could not resolve redefined name ${(Util.ids2string(redefinedTypeName.ids), "::")}".render, reporter)
                              None()
                          }
                        case _ =>
                          TypeChecker.reportError(info.posOpt, s"Currently expecting a redefinition to be followed by a single typing specialization", reporter)
                          None()
                      }
                    case _ =>
                      TypeChecker.reportError(ru.attr.posOpt, "Expecting at most a redefinition to be followed by a single typing specialization", reporter)
                      None()
                  }
                }
                val resOpt: ResolvedInfo = item match {
                  case i:SysmlAst.AllocationUsage => ResolvedInfo.AllocationUsage(owner = context, name = id)
                  case i:SysmlAst.AttributeUsage => ResolvedInfo.AttributeUsage(owner = context, name = id)
                  case i:SysmlAst.ReferenceUsage => ResolvedInfo.ReferenceUsage(owner = context, name = id)
                  case i:SysmlAst.ConnectionUsage => ResolvedInfo.ConnectionUsage(owner = context, name = id)
                  case i:SysmlAst.ItemUsage => ResolvedInfo.ItemUsage(owner = context, name = id)
                  case i:SysmlAst.PartUsage => ResolvedInfo.PartUsage(owner = context, name = id)
                  case i:SysmlAst.PortUsage => ResolvedInfo.PortUsage(owner = context, name = id)
                  case _ =>
                    halt(s"Unexpected usage: $item")
                }

                ru = ru(
                  tipeOpt = tipeOpt,
                  attr = ru.attr(
                    resOpt = Some(resOpt),
                    typedOpt = if (tipeOpt.nonEmpty) tipeOpt.get.typedOpt else info.ast.commonUsageElements.attr.typedOpt))
              } else {
                ru = info.ast.commonUsageElements
              }

              info.resOpt
            case Some(_) =>
              TypeChecker.reportError(posOpt, "Expecting usage redefinitions to be typed by an existing usage", reporter)
              None()
            case x =>
              TypeChecker.reportError(posOpt, s"Could not resolve the id $id", reporter)
              None()
          }

          val expectedOpt: Option[SAST.Typed] = ru.tipeOpt match {
            case Some(tipe) =>
              tipe.typedOpt match {
                case tOpt@Some(_) => tOpt
                case _ =>
                  val newTipeOpt = typeHierarchy.typed(scope, tipe, reporter)
                  newTipeOpt match {
                    case Some(newTipe) =>
                      ru = ru(tipeOpt = newTipeOpt)
                      newTipe.typedOpt
                    case _ =>
                      None()
                  }
              }
            case _ => None()
          }

          val (fvalue, tOpt): (Option[SAST.SysmlAst.FeatureValue], Option[SAST.Typed]) = ru.featureValue match {
            case Some(fv) =>
              var tc = this // slang uses this to change the type checkers ModeContext
              if (fv.isBound) {
                // TODO
                //reporter.warn(fv.exp.posOpt, TypeChecker.typeCheckerKind,
                //  "This is a bound/constant feature value so need to ensure any children do not reassign to it")
              }

              val (exp, to) = tc.checkExp(expectedOpt, scope, fv.exp, reporter)
              (Some(fv(exp = exp)), to)
            case _ => (None(), expectedOpt)
          }

          val resolvedTypedOpt: Option[SAST.Typed] = (tOpt, expectedOpt) match {
            case (Some(_), Some(_)) => expectedOpt
            case (Some(_), _) => tOpt
            case (_, Some(_)) => expectedOpt
            case _ => None()
          }
          resolvedTypedOpt match {
            case Some(SAST.Typed.Name(ids)) =>
              typeHierarchy.typeMap.get(ids) match {
                case Some(pd: TypeInfo.DefinitionTypeInfo) =>
                  // create a scope that contains the names from the port
                  // def (along with anything that inherits)
                  var attributeUsageScope = Scope.Local.create(scope)
                  attributeUsageScope = addMembersToScope(pd.members, attributeUsageScope)

                  val newBodyItems = checkBodyItems(
                    ISZ(attributeUsageScope), ru.definitionBodyItems, reporter)

                  ru = ru(
                    featureValue = fvalue,
                    definitionBodyItems = newBodyItems,
                    attr = ru.attr(typedOpt = resolvedTypedOpt, resOpt = resOpt))

                  return ru
                case Some(pd: TypeInfo.EnumDefinition) =>

                  if (ru.definitionBodyItems.nonEmpty) {
                    TypeChecker.reportError(ru.attr.posOpt, "Not expecting an attribute typed by an enum definition to have body items", reporter)
                  }

                  ru = ru(attr = ru.attr(typedOpt = resolvedTypedOpt, resOpt = resOpt))
                  return ru
                case x =>
                  TypeChecker.reportError(ru.attr.posOpt, "Usages must be typed by definitions", reporter)
              }
            case _ =>
              TypeChecker.reportError(ru.attr.posOpt, s"Usages must be typed", reporter)
          }
          return u

        case x =>
          TypeChecker.reportError(item.posOpt, "Usages must currently must have an identification or be a redefinition", reporter)
          return u
      }
    }

    def sanityResCheck(orig: ResolvedAttr, updated: ResolvedAttr): Unit = {

      assert (orig.resOpt.nonEmpty -->: (orig.resOpt.get == updated.resOpt.get),
        st"""${orig.resOpt.get}
            |  vs
            |${updated.resOpt.get}""".render)

      assert (orig.typedOpt.nonEmpty -->: (orig.typedOpt.get == updated.typedOpt.get),
        st"""${orig.typedOpt.get}
            |  vs
            |${updated.typedOpt.get}""".render)
    }

    item match {
      case item: SysmlAst.AllocationUsage =>
        item.commonUsageElements.attr.resOpt match {
          case Some(_: SAST.ResolvedInfo.AllocationUsage) => return item
          case _ =>
        }
        item.connectorPart match {
          case Some(b @ BinaryConnectorPart(src, dst)) =>
            return item(commonUsageElements = update(item.commonUsageElements))

          case _ =>
            TypeChecker.reportError(item.posOpt, "Only binary connections are currently supported", reporter)
            return item(commonUsageElements = update(item.commonUsageElements))
        }

      case item: SysmlAst.AttributeUsage =>
        val origResAttr = item.commonUsageElements.attr

        val updated = item(commonUsageElements = update(item.commonUsageElements))

        sanityResCheck(origResAttr, updated.commonUsageElements.attr)

        return updated

      case item: SysmlAst.ConnectionUsage =>
        item.commonUsageElements.attr.resOpt match {
          case Some(_: SAST.ResolvedInfo.ConnectionUsage) => return item
          case _ =>
        }
        item.connectorPart match {
          case Some(b @ BinaryConnectorPart(src, dst)) =>
            return item(commonUsageElements = update(item.commonUsageElements))

          case _ =>
            TypeChecker.reportError(item.posOpt, "Only binary connections are currently supported", reporter)
            return item(commonUsageElements = update(item.commonUsageElements))
        }

      case item: SysmlAst.ItemUsage =>
        item.commonUsageElements.attr.resOpt match {
          case Some(_: SAST.ResolvedInfo.ItemUsage) => return item
          case _ =>
        }
        return item(commonUsageElements = update(item.commonUsageElements))

      case item: SysmlAst.ReferenceUsage =>
        item.commonUsageElements.attr.resOpt match {
          case Some(_: SAST.ResolvedInfo.ReferenceUsage) => return item
          case _ =>
        }
        return item(commonUsageElements = update(item.commonUsageElements))

      case item: SysmlAst.PartUsage =>
        val origResAttr = item.commonUsageElements.attr

        val updated = item(commonUsageElements = update(item.commonUsageElements))

        sanityResCheck(origResAttr, updated.commonUsageElements.attr)

        return updated

      case item: SysmlAst.PortUsage =>
        val origResAttr = item.commonUsageElements.attr

        val updated = item(commonUsageElements = update(item.commonUsageElements))

        sanityResCheck(origResAttr, updated.commonUsageElements.attr)

        return updated

      case item @ SysmlAst.GumboAnnotation(sc: GclSubclause) =>
        var state = ISZ[GclStateVar]()
        for (s <- sc.state) {
          val classifier = ops.StringOps(ops.StringOps(s.classifier).replaceAllLiterally("::", "%")).split(c => c == '%')
          scope.resolveType(typeHierarchy, classifier) match {
            case Some(t: TypeInfo.PartDefinition) => state = state :+ s (classifier = st"${(t.name, "::")}".render)
            case Some(e: TypeInfo.EnumDefinition) => state = state :+ s(classifier = st"${(e.name, "::")}".render)
            case _ =>
              TypeChecker.reportError(s.posOpt, "Only expecting part or enumeration definition for state var type", reporter)
              state = state :+ s
          }
        }

        val methods: ISZ[GclMethod] = for (m <- sc.methods) yield resolveMethod(m, scope, typeHierarchy, reporter)

        return item (sc(state = state, methods = methods))

      case item @ SysmlAst.GumboAnnotation(l: GclLib) =>

        halt("Infeasible: gumbo libraries can only appear at the package level")

      case d: SysmlAst.Documentation =>

        return item

      case x =>
        TypeChecker.reportError(item.posOpt, s"Need to handle body item $x", reporter)
        return x
    }
  }

  def checkInfoOpt(scopeOpt: Option[Scope],
                   infoOpt: Option[Info],
                   posOpt: Option[Position],
                   reporter: Reporter): (Option[SAST.Typed], Option[SAST.ResolvedInfo]) = {
    infoOpt match {
      case Some(info) => return checkInfo(scopeOpt, info, posOpt, reporter)
      case _ => return (None(), None())
    }
  }

  def checkInfo(scope: Option[Scope],
                info: Info,
                posOpt: Option[Position],
                reporter: Reporter): (Option[SAST.Typed], Option[SAST.ResolvedInfo]) = {
    info match {
      case info: Info.EnumDefinition => return (info.typedOpt, info.resOpt)
      case info: Info.EnumElement =>
        // an enumeration literal named alone (through an alias, e.g. AADL_Project's `alias Periodic for
        // Supported_Dispatch_Protocols::Periodic`)
        return (info.typedOpt, info.resOpt)
      case info: Info.AttributeUsage =>
        return (info.ast.commonUsageElements.attr.typedOpt, info.resOpt)
      case info: Info.Package => return (info.typedOpt, info.resOpt)
      case _ =>
        halt(s"TODO: $info")
    }
  }

  def checkId(scope: Scope, id: AST.Id, reporter: Reporter): (Option[SAST.Typed], Option[SAST.ResolvedInfo]) = {
    val nid = ISZ(id.value)

    val infoOpt = scope.resolveName(typeHierarchy, nid)
    infoOpt match {
      case Some(info) => return checkInfo(Some(scope), info, id.attr.posOpt, reporter)
      case x =>
        reportError(id.attr.posOpt, s"Could not resolve id '${id.value}'.", reporter)
        return (None(), None())
    }
  }


  def checkSelectH(scope: Scope.Local,
                   receiverTyped: SAST.Typed,
                   ident: AST.Id,
                   typeArgs: ISZ[SAST.Typed],
                   reporter: Reporter): (Option[SAST.Typed], Option[SAST.ResolvedInfo], ISZ[SAST.Typed]) = {
    val id = ident.value

    @pure def noResult: (Option[SAST.Typed], Option[SAST.ResolvedInfo], ISZ[SAST.Typed]) = {
      return (None(), None(), typeArgs)
    }

    def errAccess(t: SAST.Typed): Unit = {
      TypeChecker.reportError(ident.attr.posOpt, s"'$id' is not a member of type '$t'.", reporter)
    }

    def checkAccess(t: SAST.Typed): (Option[SAST.Typed], Option[SAST.ResolvedInfo], ISZ[SAST.Typed]) = {
      id.native match {
        case "asInstanceOf" if typeArgs.size == 1 =>
          val asT = typeArgs(0)
          if (!asT.isInstanceOf[SAST.Typed.Name]) {
            reportError(ident.attr.posOpt, s"Cannot use 'as' on '$t'.", reporter)
          } else {
            checkTypeRelation("asInstanceOf", ident.attr.posOpt, t, asT, reporter)
          }
          return (Some(asT), asInstanceOfResOpt, ISZ())
        case _ =>
          errAccess(t)
          return noResult
      }
    }

    receiverTyped match {
      case receiverType: SAST.Typed.Name =>
        typeHierarchy.typeMap.get(receiverType.ids).get match {
          case ti: TypeInfo.EnumDefinition => {
            typeHierarchy.nameMap.get(receiverType.ids) match {
              case Some(info: Info.EnumDefinition) =>
                info.elements.get(id) match {
                  case Some(res) =>
                    return (info.elementTypedOpt, Some(res), typeArgs)
                  case _ =>
                    return checkAccess(receiverType)
                }
              case _ =>
                reportError(ident.attr.posOpt, st"Could not resolve ${(receiverType.ids, "::")}::${id}".render, reporter)
                return noResult
            }
          }
          case info: TypeInfo.AttributeDefinition =>
            info.typeRes(id) match {
              case (Some(rt), ro) =>
                // a member of an attribute (e.g. isq.T)
                return (Some(rt), ro, typeArgs)
              case (_, _) =>
                return checkAccess(receiverType)
            }

          case x =>
            halt(s"Infeasible: $x $receiverTyped")
        }
      case te: Typed.Enum =>
        typeHierarchy.nameMap.get(te.name) match {
          case Some(info: Info.EnumDefinition) =>
            info.elements.get(id) match {
              case Some(res) =>
                return (info.elementTypedOpt, Some(res), typeArgs)
              case _ =>
                errAccess(te)
                return noResult
            }
          case _ =>
            halt("Unexpected situation while type checking enum access.")
        }
      case p: Typed.Package =>
        // the package's member id: its own, an alias's target, or one its public imports bring (Lookup)
        val memberInfoOpt: Option[Info] = Lookup.member(th = typeHierarchy, ns = p.name, id = id,
          kind = LookupKind.Name, depth = 0) match {
          case Some(n) => typeHierarchy.nameMap.get(n)
          case _ => None()
        }
        val r = checkInfoOpt(None(), memberInfoOpt, ident.attr.posOpt, reporter)
        if (r._1.isEmpty) {
          TypeChecker.reportError(ident.attr.posOpt, st"'$id' is not a member of package '${(p.name, ".")}'.".render, reporter)
        }
        return (r._1, r._2, typeArgs)

      case x => halt(x.string)
    }
  }


  def checkExp(expectedOpt: Option[Typed], scope: Scope.Local, exp: AST.Exp, reporter: Reporter): (AST.Exp, Option[SAST.Typed]) = {

    def checkInvoke(invokeExp: Exp.Invoke): (AST.Exp, Option[SAST.Typed])  = {

      def checkInvokeH(tOpt: Option[SAST.Typed],
                       rOpt: Option[SAST.ResolvedInfo],
                       receiverOpt: Option[AST.Exp],
                       ident: Exp.Ident,
                       targs: ISZ[SAST.Type],
                       typeArguments: ISZ[SAST.Typed]): (AST.Exp, Option[SAST.Typed]) = {
        if (tOpt.isEmpty) {
          println(
            st"""tOpt $tOpt
                |rOpt $rOpt
                |receiverOpt $receiverOpt
                |ident $ident""".render)
          halt("Unexpected")
        }

        return (invokeExp, tOpt)
      }

      val (typeArgs, newTargs): (ISZ[SAST.Typed], ISZ[SAST.Type]) = {
        val pOpt = checkTypeArgs(invokeExp.targs)
        if (pOpt.nonEmpty) {
          pOpt.get
        } else {
          return (invokeExp, None())
        }
      }

      invokeExp.receiverOpt match {
        case Some(receiver) =>
          val (newReceiver, receiverTypeOpt) = checkExp(expectedOpt = None(), scope = scope, exp = receiver, reporter = reporter)

          val receiverType: SAST.Typed = receiverTypeOpt match {
            case Some(t) => t
            case _ => return (invokeExp(receiverOpt = Some(newReceiver)), None())
          }
          val (typedOpt, resOpt, _) = checkSelectH(
            scope = scope, receiverTyped = receiverType, ident = invokeExp.ident.id, typeArgs = typeArgs, reporter = reporter)

          val iexp = invokeExp.ident(
            attr = invokeExp.ident.attr(
              posOpt = invokeExp.ident.id.attr.posOpt,
              resOpt = Util.toSlangResolvedOpt(resOpt),
              typedOpt = Util.toSlangTypedOpt(typedOpt)))

          val r = checkInvokeH(tOpt = typedOpt, rOpt = resOpt, receiverOpt = Some(newReceiver), ident = iexp,
            targs = newTargs, typeArguments = typeArgs)
          return r

        case _ if UIF.isUif(invokeExp.ident.id.value) =>
          invokeExp.ident.id.value match {
            case UIF.RangeExpression =>
              invokeExp.args match {
                case ISZ(lhs, rhs) =>
                  checkExp(None(), scope, lhs, reporter) match {
                    case (lhsr, Some(lhst)) =>
                      checkExp(None(), scope, rhs, reporter) match {
                        case (rhsr, Some(rhst)) =>
                          if (lhst != rhst) {
                            TypeChecker.reportError(invokeExp.posOpt,
                              s"Incompatible types for range construction '$lhst' .. '$rhst'.", reporter)
                            return (invokeExp, None())
                          }
                          return (invokeExp(args = ISZ(lhsr, rhsr)), Some(rhst))
                        case _ =>
                          TypeChecker.reportError(lhs.posOpt, "Could not resolve type of right expression.", reporter)
                          return (invokeExp, None())
                      }
                    case _ =>
                      TypeChecker.reportError(lhs.posOpt, "Could not resolve type of left expression.", reporter)
                      return (invokeExp, None())
                  }

                case _ => halt("Infeasible")
              }
            case UIF.SysmlUnitExpression =>
              assert (invokeExp.args.size == 2, "Only expecting a base expression and its unit expression")
              val baseExp = invokeExp.args(0)
              val unitExp = invokeExp.args(1)
              checkExp(None(), scope, baseExp, reporter) match {
                case (baseExpR, Some(baseExpT)) =>
                  checkExp(None(), scope, unitExp, reporter) match {
                    case (unitExpR, Some(unitExpT)) =>
                      return (invokeExp(args = ISZ(baseExpR, unitExpR)), Some(unitExpT))
                    case _ =>
                      TypeChecker.reportError(baseExp.posOpt, s"Could not resolve type of unit expression ${unitExp.prettyST.render}.", reporter)
                      return (invokeExp, None())
                  }
                case _ =>
                  TypeChecker.reportError(baseExp.posOpt, "Could not resolve type of base expression.", reporter)
                  return (invokeExp, None())
              }
            case UIF.SysmlConstructorExpression =>
              // new T(a1, ..., an): T is resolved as a type (in place of the name, an identifier named and typed by the
              // type found, whose full name is its type's); the result has type T
              @pure def nameIds(e: AST.Exp): Option[ISZ[String]] = {
                e match {
                  case i: AST.Exp.Ident => return Some(ISZ(i.id.value))
                  case sel: AST.Exp.Select if sel.receiverOpt.nonEmpty =>
                    nameIds(sel.receiverOpt.get) match {
                      case Some(ids) => return Some(ids :+ sel.id.value)
                      case _ => return None()
                    }
                  case _ => return None()
                }
              }
              assert(invokeExp.args.nonEmpty, "Expecting the constructed type's name")
              val typeNameExp = invokeExp.args(0)
              val typeInfo: TypeInfo = nameIds(typeNameExp) match {
                case Some(ids) =>
                  scope.resolveType(typeHierarchy, ids) match {
                    case Some(ti) => ti
                    case _ =>
                      TypeChecker.reportError(typeNameExp.posOpt, s"Could not resolve type ${(ids, "::")}.", reporter)
                      return (invokeExp, None())
                  }
                case _ =>
                  TypeChecker.reportError(typeNameExp.posOpt, "Expecting a type name.", reporter)
                  return (invokeExp, None())
              }
              val typed: SAST.Typed = SAST.Typed.Name(typeInfo.name)
              val newTypeNameExp: AST.Exp = AST.Exp.Ident(
                id = AST.Id(typeInfo.name(typeInfo.name.size - 1), AST.Attr(typeNameExp.posOpt)),
                attr = AST.ResolvedAttr(posOpt = typeNameExp.posOpt, resOpt = None(),
                  typedOpt = Util.toSlangTypedOpt(Some(typed))))
              var newArgs = ISZ[AST.Exp](newTypeNameExp)
              for (a <- ops.ISZOps(invokeExp.args).drop(1)) {
                checkExp(None(), scope, a, reporter) match {
                  case (ar, Some(_)) => newArgs = newArgs :+ ar
                  case _ =>
                    TypeChecker.reportError(a.posOpt, s"Could not resolve type of argument ${a.prettyST.render}.", reporter)
                    return (invokeExp, None())
                }
              }
              return (invokeExp(args = newArgs), Some(typed))
            case x => halt(s"TODO: need to handle UIF ${invokeExp.prettyST.render}")
          }

        case _ =>
          val (typedOpt, resOpt) = checkId(scope, invokeExp.ident.id, reporter)
          val iexp = invokeExp.ident(
            attr = invokeExp.ident.attr(
              posOpt = invokeExp.ident.id.attr.posOpt,
              resOpt = Util.toSlangResolvedOpt(resOpt),
              typedOpt = Util.toSlangTypedOpt(typedOpt)))
          val r = checkInvokeH(tOpt = typedOpt, rOpt = resOpt, receiverOpt = None(), ident = iexp,
            targs = newTargs, typeArguments = typeArgs)
          return r
      }
    }

    def checkIdent(identExp: AST.Exp.Ident): (AST.Exp, Option[SAST.Typed]) = {
      val (typedOpt, resOpt) = checkId(scope, identExp.id, reporter)
      val newIdentExp = identExp // TODO
      val newExp: AST.Exp.Ref = newIdentExp
      if (typedOpt.isEmpty) {
        return (newExp.asExp, typedOpt)
      }

      return (newIdentExp(attr = newIdentExp.attr(
        resOpt = Util.toSlangResolvedOpt(resOpt),
        typedOpt = Util.toSlangTypedOpt(typedOpt))), typedOpt)
    }

    def checkBinary(binary: AST.Exp.Binary): (AST.Exp, Option[SAST.Typed]) = {
      val lhs = checkExp(None(), scope, binary.left, reporter)

      val rhs = checkExp(None(), scope, binary.right, reporter)

      (lhs, rhs) match {
        case ((lhsR, Some(lhsT: SAST.Typed.Name)), (rhsR, Some(rhsT: SAST.Typed.Name))) =>
          if (lhsT == rhsT){
            return (binary, Some(rhsT))
          }
          val measureReferencesUnitPrefix = ISZ("MeasurementReferences", "UnitPrefix")
          if(lhsT.ids == measureReferencesUnitPrefix && rhsT.ids != measureReferencesUnitPrefix) {
            return (binary, Some(rhsT))
          }
          if(lhsT.ids != measureReferencesUnitPrefix && rhsT.ids == measureReferencesUnitPrefix) {
            return (binary, Some(lhsT))
          }
        case _ =>
      }

      return (binary, None())
    }

    def checkTypeArgs(tas: ISZ[AST.Type]): Option[(ISZ[SAST.Typed], ISZ[SAST.Type])] = {
      var typeArgs = ISZ[SAST.Typed]()
      var newTargs = ISZ[SAST.Type]()
      for (targ <- for(t <- tas) yield Util.toSysmlType(t)) {
        val tipeOpt = typeHierarchy.typed(scope, targ, reporter)
        tipeOpt match {
          case Some(tipe) if tipe.typedOpt.nonEmpty =>
            typeArgs = typeArgs :+ tipe.typedOpt.get
            newTargs = newTargs :+ tipe
          case _ =>
            return None()
        }
      }
      return Some((typeArgs, newTargs))
    }

    def checkSelect(selectExp: AST.Exp.Select): (AST.Exp, Option[SAST.Typed]) = {

      val (typeArgs, newTargs): (ISZ[SAST.Typed], ISZ[SAST.Type]) = {
        val pOpt = checkTypeArgs(selectExp.targs)
        if (pOpt.nonEmpty) {
          pOpt.get
        } else {
          return (selectExp, None())
        }
      }

      val tr: (AST.Exp.Select, Option[SAST.Typed]) = {
        selectExp.receiverOpt match {
          case Some(receiverType) =>
            val (newReceiver, receiverTypeOpt) = checkExp(None(), scope, receiverType, reporter)
            receiverTypeOpt match {
              case Some(rcvType) =>
                val (typedOpt, resOpt, typedArgsOpt) = checkSelectH(
                  scope = scope, receiverTyped = rcvType, ident = selectExp.id, typeArgs = typeArgs, reporter = reporter)
                (selectExp(
                  receiverOpt = Some(newReceiver),
                  attr = selectExp.attr(
                    resOpt = Util.toSlangResolvedOpt(resOpt),
                    typedOpt = Util.toSlangTypedOpt(typedOpt)
                  )),
                  typedOpt)
              case _ =>
                (selectExp, None())
            }
          case _ =>
            val (typedOpt, resOpt) = checkId(scope, selectExp.id, reporter)
            // TODO can't do this since we sysml has its own resolutions
            // (selectExp(targs = newTargs, attr = selectExp.attr(typedOpt = typedOpt, resOpt = resOpt)), typedOpt, typeArgs)
            (selectExp(
              attr = selectExp.attr(
                resOpt = Util.toSlangResolvedOpt(resOpt),
                typedOpt =Util.toSlangTypedOpt(typedOpt)
              )),
              typedOpt)
        }
      }

      val (newExp, typedOpt) = tr

      if (typedOpt.isEmpty) {
        return (newExp, typedOpt)
      }

      return (newExp, typedOpt)
    }

    def checkExpH(): (AST.Exp, Option[SAST.Typed]) = {
      exp match {
        case exp: AST.Exp.Select => return checkSelect(exp)
        case exp: AST.Exp.Binary => return checkBinary(exp)
        case exp: AST.Exp.Ident => return checkIdent(exp)
        case exp: AST.Exp.Invoke => return checkInvoke(exp)
        //case exp: AST.Exp.LitB => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        case exp: AST.Exp.LitB => return (exp, Some(SAST.Typed.Name(ISZ("ScalarValues", "Boolean"))))
        case exp: AST.Exp.LitC => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        case exp: AST.Exp.LitF32 => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        case exp: AST.Exp.LitF64 => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        case exp: AST.Exp.LitR => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        case exp: AST.Exp.LitString => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        //case exp: AST.Exp.LitZ => return (exp, Util.toSysmlTypedOpt(exp.typedOpt))
        case exp: AST.Exp.LitZ => return (exp, Some(SAST.Typed.Name(ISZ("ScalarValues", "Integer"))))
        case _ =>
          //halt(s"TODO $exp")
          TypeChecker.reportError(exp.posOpt, s"checkExpH $exp", reporter)
          return (exp, None())
      }
    }

    val r = checkExpH()
    r._2 match {
      case Some(t) =>
        expectedOpt match {
          case Some(expected) if expected == t =>
          case Some(expected) =>
            // it doesn't seem correct to do the second isSubtype, but it matches KerML's
            // typeConform
            // https://github.com/Systems-Modeling/SysML-v2-Pilot-Implementation/blob/abd742a79db32d6e4c7c7552e91053522f195db2/org.omg.kerml.xtext/src/org/omg/kerml/xtext/validation/KerMLValidator.xtend#L1123-L1125
            if (!typeHierarchy.isSubType(t, expected) &&
              !typeHierarchy.isSubType(expected, t)) {

              if (!typeHierarchy.mimicSysml(expected, t)) {
                TypeChecker.reportError(exp.posOpt, st"Expecting type '${Util.printTyped(expected)}' but '${Util.printTyped(t)}' found.".render, reporter)
              }
            }
          case _ =>
        }
      case _ =>
    }
    return r
  }

  def checkTypeRelation(title: String, posOpt: Option[Position], expectedType: SAST.Typed, t: SAST.Typed, reporter: Reporter): B = {
    if (t != expectedType && typeHierarchy.isSubType(expectedType, t)) {
      // OK
    } else {
      if (t == expectedType) {
        reportWarn(posOpt,
          s"Unnecessary $title because it is always going to be successful (i.e.,  $t ≡ $expectedType).", reporter)
        return F
      } else if (typeHierarchy.glb(ISZ(expectedType, t)).isEmpty) {
        reportError(posOpt,
          s"Fruitless $title because it is always going to be unsuccessful (i.e., $t and $expectedType do not have a common subtype).", reporter)
        return F
      }
    }
    return T
  }
}
