// #Sireum
package org.sireum.hamr.sysml.instantiation

import org.sireum._
import org.sireum.hamr.ir
import org.sireum.hamr.ir.SysmlAst.{GumboAnnotation, OccurrenceBasicUsagePrefix, OccurrenceEndUsagePrefix, OccurrenceUsagePrefix}
import org.sireum.hamr.ir.util.AadlUtil
import org.sireum.hamr.ir._
import org.sireum.hamr.sysml.parser.UIF
import org.sireum.hamr.sysml.stipe.{TypeChecker, TypeHierarchy}
import org.sireum.hamr.sysml.symbol.{Info, Scope, TypeInfo, Util}
import org.sireum.lang.{ast => AST}
import org.sireum.message.{FlatPos, Position, Reporter}
import org.sireum.U32._

object Instantiate {

  val instantiatorKey: String = "Declarative AIR Instantiator"

  def instantiate(topUnits: ISZ[SysmlAst.TopUnit], typeHierarchy: TypeHierarchy, reporter: Reporter): (Option[(TypeHierarchy, ISZ[(Aadl, Option[Position])])]) = {

    val defaultFileUri: Option[String] = if (topUnits.nonEmpty) topUnits(0).fileUri else None()
    val defaultReporterPos: Option[Position] = Some(FlatPos(uriOpt = defaultFileUri, beginLine32 = u32"0", beginColumn32 = u32"0", endLine32 = u32"0", endColumn32 = u32"0", offset32 = u32"0", length32 = u32"0"))

    var actualProcessorBindings: HashMap[ISZ[String], ir.Property] = HashMap.empty

    var dataComponents: Map[ISZ[String], ir.Component] = Map.empty

    // the data types processDatatype is instantiating: a GUMBO block that names one (its own type, or a type that
    // holds it, in a function's parameter or result or a state variable) counts it as resolved instead of
    // instantiating it again (gumboAnnexes)
    var datatypesInProgress: Set[ISZ[String]] = Set.empty

    var hasGumbo: B = F

    // enumWrapperOf's results, by data def name
    var enumWrappers: HashMap[ISZ[String], Option[(TypeInfo.EnumDefinition, ISZ[ir.Property])]] = HashMap.empty

    // the enum wrappers checkEnumWrapperGumbo has checked, over all system roots (each root instantiates a wrapper
    // again), so that each one's error is reported once
    var enumWrappersChecked: Set[ISZ[String]] = Set.empty

    def getDefinition(t: Typed): Option[TypeInfo.DefinitionTypeInfo] = {
      t match {
        case t: Typed.Name =>
          typeHierarchy.typeMap.get(t.ids) match {
            case Some(ti: TypeInfo.PartDefinition) => return Some(ti)
            case _ => return None()
          }
        case _ =>
          return None()
      }
    }

    def process(): Option[(TypeHierarchy, ISZ[(Aadl, Option[Position])])] = {

      val systemRoots: ISZ[TypeInfo.PartDefinition] = InstantiateUtil.getSystemRoots(typeHierarchy)

      if (systemRoots.isEmpty) {
        reportErrorH(None(), "Could not find any system roots to instantiate")
        return (None())
      }

      var aadls: ISZ[(ir.Aadl, Option[Position])] = ISZ()
      for (sysRoot <- systemRoots) {

        dataComponents = Map.empty
        datatypesInProgress = Set.empty
        actualProcessorBindings = HashMap.empty
        hasGumbo = F

        val projRoot = getPath(sysRoot.posOpt)

        val gumboLibraries: ISZ[ir.AnnexLib] = getGumboLibraries(projRoot.get.up)
        hasGumbo = gumboLibraries.nonEmpty

        val rootIdName = st"${sysRoot.id}_Instance".render
        val system = instantiateComponent(sysRoot, F, ISZ(rootIdName), sysRoot.posOpt)

        if (hasGumbo) {
          injectAadlBaseTypes()
        }

        // AIR names the AADL base types as AADL does, and an enum-wrapping data def by its enum def (AirNames)
        aadls = aadls :+ (AirNames.toAir(ir.Aadl(
          components = ISZ(system),
          annexLib = gumboLibraries,
          dataComponents = dataComponents.values), enumWrapperRenames()), sysRoot.posOpt)
      }

      return Some((typeHierarchy, aadls))
    }

    def getGumboLibraries(projRoot: Os.Path): ISZ[ir.AnnexLib] = {
      var gumboLibraries: ISZ[ir.AnnexLib] = ISZ()
      for (t <- topUnits;
           te <- t.packageBodyElements) {
        te match {
          case p: SysmlAst.Package =>
              for (e <- p.packageElements) {
                e match {
                  case GumboAnnotation(lib: GclLib) =>
                    Util.getId(idOpt = p.identification, specializations = ISZ(),
                      posOpt = p.posOpt, toolKind = Instantiate.instantiatorKey, reporter = reporter) match {
                      case (Some(id), posOpt) =>

                        val imports = p.packageElements.filter(i => i.isInstanceOf[SysmlAst.Import]).asInstanceOf[ISZ[SysmlAst.Import]]

                        // FIXME: package level gumbo libraries should be resolved during type checking
                        var methods: ISZ[GclMethod] = ISZ()
                        for (m <- lib.methods) {
                          val scope = Scope.Global(ISZ(id), imports, ISZ(id))
                          val rmethod = TypeChecker.resolveMethod(m, scope, typeHierarchy, reporter)
                          methods = methods :+ rmethod

                          for (p <- rmethod.sig.params) {
                            val t1 =  p.tipe.typedOpt.get.asInstanceOf[AST.Typed.Name].ids
                            processDatatype(t1, ISZ()) match {
                              case Some(x) =>
                              case _ =>
                                reportErrorH(p.id.attr.posOpt, s"Unable to resolve parameter's type: ${p.id.value}")
                            }
                          }

                          val t2 = rmethod.sig.returnType.typedOpt.get.asInstanceOf[AST.Typed.Name].ids
                          processDatatype(t2, ISZ()) match {
                            case Some(x) =>
                            case _ =>
                              reportErrorH(m.posOpt, s"Unable to resolve method's return type")
                          }
                        }

                        gumboLibraries = gumboLibraries :+ lib(
                          containingPackage = ir.Name(ISZ(id), posOpt),
                          methods = methods)
                      case _ =>
                        reportErrorH(p.posOpt, "Could not resolve package name")
                    }
                  case _ =>
                }
              }
        }
      }

      return gumboLibraries
    }

    def getDirection(v: Option[SysmlAst.FeatureDirection.Type]): Option[ir.Direction.Type] = {
      v match {
        case Some(SysmlAst.FeatureDirection.In) => return Some(ir.Direction.In)
        case Some(SysmlAst.FeatureDirection.Out) => return Some(ir.Direction.Out)
        case Some(SysmlAst.FeatureDirection.InOut) => return Some(ir.Direction.InOut)
        case _ => return None()
      }
    }

    def instantiateComponent(p: TypeInfo.DefinitionTypeInfo, processingDatatype: B, idPath: ISZ[String], posOpt: Option[Position]): ir.Component = {
      assert(InstantiateUtil.isAadlComponent(p.name, typeHierarchy))

      // an AADL data part def wrapping an enum def is that enumeration (enumWrapperOf)
      enumWrapperOf(p.name) match {
        case Some((e, ownProperties)) => return processEnumWrapper(p.name, e, ownProperties, idPath)
        case _ =>
      }

      val category: ir.ComponentCategory.Type = {
        if (InstantiateUtil.isAadlSystemOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.System
        else if (InstantiateUtil.isAadlVirtualProcessorOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.VirtualProcessor
        else if (InstantiateUtil.isAadlProcessorOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.Processor
        else if (InstantiateUtil.isAadlProcessOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.Process
        else if (InstantiateUtil.isAadlThreadOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.Thread
        else if (InstantiateUtil.isAadlDataOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.Data
        else if (InstantiateUtil.isAadlAbstractOpt(p.typedOpt, typeHierarchy)) ir.ComponentCategory.Abstract
        else if (InstantiateUtil.isAadlCategoryOpt(p.typedOpt, InstantiateUtil.AadlDeviceName, typeHierarchy)) ir.ComponentCategory.Device
        else if (InstantiateUtil.isAadlCategoryOpt(p.typedOpt, InstantiateUtil.AadlMemoryName, typeHierarchy)) ir.ComponentCategory.Memory
        else if (InstantiateUtil.isAadlCategoryOpt(p.typedOpt, InstantiateUtil.AadlBusName, typeHierarchy)) ir.ComponentCategory.Bus
        else if (InstantiateUtil.isAadlCategoryOpt(p.typedOpt, InstantiateUtil.AadlVirtualBusName, typeHierarchy)) ir.ComponentCategory.VirtualBus
        else ir.ComponentCategory.Subprogram
      }
      if (category == ir.ComponentCategory.Subprogram) {
        reportErrorH(p.posOpt, s"Only expecting system, processor, virtual processor, process, thread, data, abstract, device, memory, bus or virtual bus components: ${p}")
      }
      if (p.members.itemUsages.nonEmpty) {
        reportErrorH(p.posOpt, s"Currently not expecting item usages for a $category component")
      }

      val componentName = st"${(p.name, "::")}".render

      val isArray = InstantiateUtil.isAadlArray(p, typeHierarchy)
      val isStruct = InstantiateUtil.isAadlStruct(p, typeHierarchy)

      val members: ISZ[Info.UsageInfo] = {
        var ret: ISZ[Info.UsageInfo] = ISZ()

        for (m <- p.members.referenceUsages.values) {
          if (isStruct) {
            assert (processingDatatype)
            if (isDatatype(m.typedOpt.get)) {
              ret = ret :+ m
            } else {
              reportErrorH(p.posOpt, s"Unexpected reference usage for an AADL $category component")
            }
          } else {
            reportErrorH(m.posOpt, s"Currently not expecting reference usages for a $category component")
          }
        }

        if (processingDatatype) {
          for (pmember <- p.members.partUsages.values ) {
            if (isArray) {
              pmember.id match {
                case "Base_Type" =>
                  processDatatype(getDefinition(pmember.typedOpt.get).get.name, idPath :+ pmember.id)
                  ret = ret :+ pmember
                case x =>
                  reportErrorH(pmember.posOpt, s"Unexpected part usage for an AADL array")
              }
            }
            else if (isDatatype(pmember.typedOpt.get)) {
              ret = ret :+ pmember
            } else if (!allowedDataComponentMembers(p, pmember)) {
              reportErrorH(pmember.posOpt, s"Unexpected part usage for an AADL $category component")
            }
          }

          for (pmember <- p.members.attributeUsages.values) {
            if (isArray) {
              pmember.id match {
                case "Data_Size" => ret = ret :+ pmember
                case "Dimensions" => ret = ret :+ pmember
                case "Array_Size_Kind" =>  ret = ret :+ pmember
                case x =>
                  if (!allowedDataComponentMembers(p, pmember)) {
                    reportErrorH(p.posOpt, s"Unexpected attribute usage for an AADL array")
                  }
              }
            }
            else if (isDatatype(pmember.typedOpt.get)) {
              ret = ret :+ pmember
            } else if (!allowedDataComponentMembers(p, pmember)) {
              reportErrorH(p.posOpt, s"Unexpected attribute usage for an AADL $category component")
            }
          }
        } else {
          ret = p.members.partUsages.values.asInstanceOf[ISZ[Info.UsageInfo]]
        }
        ret
      }

      assert (isArray -->: (members.size <= 4), members.size.string)
      processActualProcessorBindings(idPath, p.members.allocationUsages)

      var subcomponents: ISZ[ir.Component] = ISZ()
      if (!isArray) {
        for (member <- members) {
          if (InstantiateUtil.isAadlComponentOpt(member.typedOpt, typeHierarchy)) {
            getDefinition(member.typedOpt.get) match {
              case Some(x) =>
                if (!processingDatatype || isDatatype(member.typedOpt.get)) {
                  var sub = instantiateComponent(
                    x, processingDatatype, idPath :+ member.id, member.posOpt)
                  // merge component-level properties declared at the usage site (e.g.
                  // Ros_Namespace) on top of the ones from the component definition
                  val usageProps = bodyItemProperties(member.ast.commonUsageElements.definitionBodyItems)
                  if (usageProps.nonEmpty) {
                    sub = sub(properties = sub.properties ++ usageProps)
                  }
                  // apply usage-site port refinements (e.g. an overriding Ros_Topic_Name on
                  // a redefined port) on top of the definition's port properties
                  val portRefinements = usageSitePortProperties(member.ast.commonUsageElements.definitionBodyItems)
                  if (portRefinements.nonEmpty) {
                    sub = sub(features = mergePortRefinements(sub.features, portRefinements))
                  }
                  subcomponents = subcomponents :+ sub
                }

                if (processingDatatype) {
                  processDatatype(getDefinition(member.typedOpt.get).get.name, idPath :+ member.id)
                }
              case _ =>
                getEnumerationDefinition(member.typedOpt.get) match {
                  case Some(e) =>
                    subcomponents = subcomponents :+ processEnum(e, idPath :+ member.id)
                  case _ =>
                }
            }

          } else {
            reportErrorH(member.posOpt,
              st"Part usages of $category must be a descendant of one of the following: ${(AadlUtil.validSubcomponents.get(category).get, ", ")}".render)
          }
        }
      }

      def getQueueSize(portName: String, optPosOpt: Option[Position], definitionBodyItems: ISZ[SysmlAst.DefinitionBodyItem]): Property = {
        var queueSize: Z = 1
        for (b <- definitionBodyItems) {
          b match {
            case SysmlAst.AttributeUsage(prefix, cue @ SysmlAst.CommonUsageElements(
              _, _, ISZ(SysmlAst.RedefinitionsSpecialization(ISZ(SysmlAst.Name(ISZ(SysmlAst.Id("Queue_Size")))))), fv, _, _))=>
              fv match {
                case Some(f) =>
                  // (also written with the property's constructor, new Queue_Size(n): constructedValue)
                  constructedValue(f.exp) match {
                    case AST.Exp.LitZ(value) =>
                      if (value < 1) {
                        reportErrorH(optPosOpt, "Queue size must be greater than 0")
                      }
                      queueSize = value
                    case _ =>
                      reportErrorH(optPosOpt, "Expected an integer")
                  }
                case _ =>
                  reportErrorH(optPosOpt, "Queue size must be provided")
              }
            case _ =>
          }
        }
        return Property(
          name = ir.Name(name = ISZ("Communication_Properties::Queue_Size"), pos = optPosOpt),
          propertyValues = ISZ(UnitProp(value = queueSize.string, unit = None())),
          appliesTo = ISZ())
      }

      def getPayloadType(portName: String, optPosOpt: Option[Position], definitionBodyItems: ISZ[SysmlAst.DefinitionBodyItem]): Option[ir.Classifier] = {
        for (b <- definitionBodyItems) {
          b match {
            case SysmlAst.ReferenceUsage (prefix, cue @ SysmlAst.CommonUsageElements(
              _, _, ISZ(SysmlAst.RedefinitionsSpecialization(ISZ(SysmlAst.Name(ISZ(SysmlAst.Id("type"))))), _), _, _, _)) =>
              cue.attr.typedOpt match {
                case Some(n: Typed.Name) =>
                  if (isValidDatatype(n.ids)) {
                    processDatatype(n.ids, ISZ(portName))
                    return Some(ir.Classifier(st"${(airDatatypeName(n.ids), "::")}".render))
                  } else {
                    reportErrorH(optPosOpt,
                      st"Data port type must be an enum or a descendant of ${(InstantiateUtil.AadlDataName, "::")}".render)
                  }
                case _ =>
                  reportWarnH(b.posOpt, s"The payload type for ${componentName}'s $portName data port was not resolved")
                  return None()
              }
            case _ =>
          }
        }
        return None()
      }

      assert(isArray -->: p.members.portUsages.isEmpty)

      var features: HashSMap[ISZ[String], ir.FeatureEnd] = HashSMap.empty
      // (not the AADL working group's AADL::Thread::Dispatch, which every thread inherits: an AADL thread's
      // dispatch is no feature of it in AIR, as in AADL)
      for (portUsage <- p.members.portUsages.entries if !InstantiateUtil.isAadlThreadDispatch(portUsage._2)) {
        val portName = idPath :+ portUsage._1
        portUsage._2.typedOpt match {
          case Some(t: Typed.Name) =>
            // dispatch on the AADL port category, resolved subtype-aware so that a
            // library port def wrapping an AADL port (e.g. HAMR_AADL::EventDataPort)
            // is recognized
            val portCategoryName: ISZ[String] =
              if (InstantiateUtil.isAadlDataPort(t.ids, typeHierarchy)) InstantiateUtil.AadlDataPortName
              else if (InstantiateUtil.isAadlEventDataPort(t.ids, typeHierarchy)) InstantiateUtil.AadlEventDataPortName
              else if (InstantiateUtil.isAadlEventPort(t.ids, typeHierarchy)) InstantiateUtil.AadlEventPortName
              else t.ids
            // properties declared directly on the port usage (e.g. Ros_Topic_Name,
            // Port_Provenance)
            val portProps: ISZ[ir.Property] = bodyItemProperties(portUsage._2.ast.commonUsageElements.definitionBodyItems)
            portCategoryName match {
              case ISZ("AADL", "DataPort") =>
                val pType = getPayloadType(portUsage._1, portUsage._2.posOpt, portUsage._2.ast.commonUsageElements.definitionBodyItems)
                val queueSize = getQueueSize(portUsage._1, portUsage._2.posOpt, portUsage._2.ast.commonUsageElements.definitionBodyItems)
                val direction: Direction.Type = getPortUsageDirection(portUsage._2.ast) match {
                  case (Some(u), Some(r)) =>
                    if (u != r) {
                      reportErrorH(portUsage._2.posOpt, "Port usage direction and feature direction must be the same")
                    }
                    u
                  case (None(), Some(r)) => r
                  case (Some(u), None()) =>
                    reportWarnH(portUsage._2.posOpt, "Port direction must be supplied on the feature")
                    u
                  case _ =>
                    reportErrorH(portUsage._2.posOpt, "Port usage direction must be supplied on the feature")
                    Direction.None
                }
                features = features + portName ~> ir.FeatureEnd(
                  identifier = ir.Name(portName, portUsage._2.posOpt),
                  direction = direction,
                  category = ir.FeatureCategory.DataPort,
                  classifier = pType,
                  properties = ISZ(queueSize) ++ portProps,
                  uriFrag = "")
              case ISZ("AADL", "EventDataPort") =>
                val pType = getPayloadType(portUsage._1, portUsage._2.posOpt, portUsage._2.ast.commonUsageElements.definitionBodyItems)
                val queueSize = getQueueSize(portUsage._1, portUsage._2.posOpt, portUsage._2.ast.commonUsageElements.definitionBodyItems)
                val direction: Direction.Type = getPortUsageDirection(portUsage._2.ast) match {
                  case (Some(u), Some(r)) =>
                    if (u != r) {
                      reportErrorH(portUsage._2.posOpt, "Port usage direction and feature direction")
                    }
                    u
                  case (None(), Some(r)) => r
                  case (Some(u), None()) =>
                    reportWarnH(portUsage._2.posOpt, "Port direction must be supplied on the feature")
                    u
                  case _ =>
                    reportErrorH(portUsage._2.posOpt, "Port direction must be supplied on the feature")
                    Direction.None
                }
                features = features + portName ~> ir.FeatureEnd(
                  identifier = ir.Name(portName, portUsage._2.posOpt),
                  direction = direction,
                  category = ir.FeatureCategory.EventDataPort,
                  classifier = pType,
                  properties = ISZ(queueSize) ++ portProps,
                  uriFrag = "")
              case ISZ("AADL", "EventPort") =>
                // An event port queues its arrivals just as an event data port does -- it carries
                // no payload, but the count of pending events is still bounded by Queue_Size --
                // so the property is read here for the same reason as in the two branches above.
                val queueSize = getQueueSize(portUsage._1, portUsage._2.posOpt, portUsage._2.ast.commonUsageElements.definitionBodyItems)
                val direction: Direction.Type = getPortUsageDirection(portUsage._2.ast) match {
                  case (Some(d), _) => d
                  case _ =>
                    reportErrorH(portUsage._2.posOpt, "Port direction must be supplied on the usage for event ports")
                    Direction.None
                }
                features = features + portName ~> ir.FeatureEnd(
                  identifier = ir.Name(portName, portUsage._2.posOpt),
                  direction = direction,
                  category = ir.FeatureCategory.EventPort,
                  classifier = None(),
                  properties = ISZ(queueSize) ++ portProps,
                  uriFrag = "")
              case x =>
                reportErrorH(portUsage._2.posOpt, s"Unexpected port type $x p")
            }
          case x =>
            reportErrorH(portUsage._2.posOpt, s"Port usages should have been resolved to Typed.Name but found $x")
        }
      }

      assert (isArray -->: p.members.connectionUsages.isEmpty)
      var connections: ISZ[ir.Connection] = ISZ()
      for (f <- p.members.connectionUsages.entries) {
        connections = connections :+
          processConnection(
            idPath = idPath,
            connectionName = f._1,
            c = f._2,
            features = features,
            posOpt = f._2.posOpt)
      }

      val classifier: Option[ir.Classifier] = Some(ir.Classifier(st"${(p.name, "::")}".render))

      val (properties, annexes): (ISZ[ir.Property], ISZ[ir.Annex]) = {
        if (isArray) {
          def getUsage(id: String): Option[Info.UsageInfo] = {
            for (m <- members if m.id == id) {
              return Some(m)
            }
            return None()
          }
          def getFeatureValue(id: String): Option[SysmlAst.FeatureValue]= {
            getUsage(id) match {
              case Some(u) => return u.ast.commonUsageElements.featureValue
              case _ =>
            }
            return None()
          }

          var arrayProperties = ISZ[ir.Property](
            ir.Property(
              name = ir.Name(ISZ("Data_Model::Data_Representation"), None()),
              propertyValues = ISZ(ir.ValueProp("Array")),
              appliesTo = ISZ())
          )

          getUsage("Base_Type") match {
            case Some(n) =>
              // TODO: check if base type extends data
              n.typedOpt match {
                case Some(t: Typed.Name)=>
                  val baseTypeClassifier = st"${(airDatatypeName(t.ids), "::")}".render
                  arrayProperties = arrayProperties :+ ir.Property(
                    name = ir.Name(ISZ("Data_Model::Base_Type"), None()),
                    propertyValues = ISZ(ir.ClassifierProp(baseTypeClassifier)),
                    appliesTo = ISZ())
                case _ =>
                  halt("")
              }
            case _ =>
          }

          getFeatureValue("Dimensions") match {
            case Some(fv) =>
              val x = processValue(fv.exp)
              arrayProperties = arrayProperties :+ ir.Property(
                name = ir.Name(ISZ("Data_Model::Dimension"), None()),
                propertyValues = x,
                appliesTo = ISZ())
            case _ =>
          }
          getFeatureValue("Data_Size") match {
            case Some(fv) =>
              val x = processValue(fv.exp)
              arrayProperties = arrayProperties :+ ir.Property(
                name = ir.Name(ISZ("Memory_Properties::Data_Size"), None()),
                propertyValues = x,
                appliesTo = ISZ())
            case _ =>
          }
          getFeatureValue("Array_Size_Kind") match {
            case Some(fv) =>
              fv.exp match {
                case r: AST.Exp.Ref =>
                  arrayProperties = arrayProperties :+ ir.Property(
                    name = ir.Name(ISZ("HAMR::Array_Size_Kind"), None()),
                    propertyValues = ISZ(ir.ValueProp("Fixed")),
                    appliesTo = ISZ())
                case _ =>
                  halt("")
              }
            case _ =>
          }
          // an array keeps its GUMBO blocks too, so that GclResolver reports a data invariant on an array type (a
          // positioned error) instead of the block being dropped
          val arrayAnnexes: ISZ[ir.Annex] = p match {
            case t: TypeInfo.PartDefinition => gumboAnnexes(t)
            case _ => ISZ()
          }
          (arrayProperties, arrayAnnexes)
        } else {
          p match {
            case t: TypeInfo.PartDefinition =>

              val properties_ : ISZ[ir.Property] = processProperties(t) ++ getActualProcessorBindings(idPath)

              (properties_, gumboAnnexes(t))
            case _ => (ISZ(), ISZ())
          }
        }
      }


      val id: ISZ[String] =
        if (processingDatatype && idPath.nonEmpty)
          ISZ(ops.ISZOps(idPath).last)
        else idPath

      return ir.Component(
        identifier = ir.Name(name = id, pos = posOpt),
        category = category,
        classifier = classifier,
        features = features.values.asInstanceOf[ISZ[ir.Feature]],
        subComponents = subcomponents,
        connections = connections,
        connectionInstances = ISZ(),
        properties = properties,
        flows = ISZ(),
        modes = ISZ(),
        annexes = annexes,
        uriFrag = "")
    }

    /** The GUMBO blocks of part def t and of its ancestors, t's first, each with the name of the part def that
      * declares it. Only reads the part defs: gumboAnnexes and checkEnumWrapperGumbo build on it. */
    def gumboBlocks(t: TypeInfo.PartDefinition): ISZ[(ISZ[String], ir.GclSubclause)] = {
      var defs: ISZ[TypeInfo.PartDefinition] = ISZ(t)
      for (ancestor <- t.ancestors) {
        typeHierarchy.typeMap.get(ancestor.ids) match {
          case Some(parent: TypeInfo.PartDefinition) =>
            defs = defs :+ parent
          case _ =>
        }
      }

      var r: ISZ[(ISZ[String], ir.GclSubclause)] = ISZ()
      for (d <- defs) {
        for (b <- d.ast.bodyItems) {
          b match {
            case SysmlAst.GumboAnnotation(gumbo: ir.GclSubclause) =>
              r = r :+ ((d.name, gumbo))
            case _ =>
          }
        }
      }
      return r
    }

    /** The GUMBO annexes of part def t's component: one for each GUMBO block of t and of its ancestors
      * (gumboBlocks), with the types that the blocks' subclause methods and state variables name processed
      * (processDatatype). Sets hasGumbo when there is one. Every component gets its blocks from here, an AADL array
      * included, but an enum-wrapping data def (processEnumWrapper), whose blocks are an error
      * (checkEnumWrapperGumbo). */
    def gumboAnnexes(t: TypeInfo.PartDefinition): ISZ[ir.Annex] = {
      /** Whether datatype ids is resolved: processDatatype is instantiating it (the block names its own type, or a
        * type that holds it; it is a data component once done), or processDatatype gives its data component. */
      def resolvedDatatype(ids: ISZ[String]): B = {
        return datatypesInProgress.contains(ids) || processDatatype(ids, ISZ()).nonEmpty
      }

      var as: ISZ[ir.Annex] = ISZ()
      for (block <- gumboBlocks(t)) {
        val gumbo = block._2
        hasGumbo = T

        for (m <- gumbo.methods) {
          for (param <- m.sig.params) {
            val t1 = param.tipe.typedOpt.get.asInstanceOf[AST.Typed.Name].ids
            val d1 = resolvedDatatype(t1)
            assert(d1, s"Type $t1 not resolved for subclause method ${m.sig.id.value}'s ${param.id.value} param")
          }

          val t2 = m.sig.returnType.typedOpt.get.asInstanceOf[AST.Typed.Name].ids
          val d2 = resolvedDatatype(t2)
          assert(d2, s"Return type $t2 not resolved for subclause method ${m.sig.id.value}")
        }

        for (s <- gumbo.state) {
          val t3 = ops.StringOps(ops.StringOps(s.classifier).replaceAllLiterally("::", "!")).split(c => c == '!')
          val d3 = resolvedDatatype(t3)
          assert(d3, s"Type ${t3} not resolved for state var ${s.name}")
        }

        as = as :+ ir.Annex("GUMBO", gumbo)
      }
      return as
    }

    def getActualProcessorBindings(ids: ISZ[String]): ISZ[ir.Property] = {
      var ret: ISZ[Property] = ISZ()
      var currentPath = ISZ[String]()
      for (id <- ids) {
        currentPath = currentPath :+ id
        actualProcessorBindings.get(currentPath) match {
          case Some(p) => ret = ret :+ p
          case _ =>
        }
      }
      return ret
    }

    def processActualProcessorBindings(idPath: ISZ[String], allocationUsages: HashSMap[String, Info.AllocationUsage]): Unit = {
      for (au <- allocationUsages.entries) {
        au._2.ast.commonUsageElements.tipeOpt match {
          case Some(t: Type.Named) if (Util.ids2string(t.name.ids)) == ISZ("Deployment_Properties", "Actual_Processor_Binding") =>
            (au._2.srcAst, au._2.dstAst) match {
              case (Some(src), Some(dst)) =>
                // srcName/dstName are paths relative to the part that owns the allocation
                val srcPath = idPath ++ au._2.srcName
                val dstPath = idPath ++ au._2.dstName
                val prop = ir.Property(
                  name = ir.Name(ISZ("Deployment_Properties::Actual_Processor_Binding"), au._2.posOpt),
                  propertyValues = ISZ(ir.ReferenceProp(value = ir.Name(dstPath, au._2.posOpt))),
                  appliesTo = ISZ())
                actualProcessorBindings = actualProcessorBindings + srcPath ~> prop
              case _ =>
                reportErrorH(au._2.posOpt, "Did not resolve one of the part usages")
            }
            assert(T)
          case _ =>
        }
      }
    }

    /** e's value argument if e constructs a value from one, `new T(v)` (e.g. a property's value written with the
      * property's constructor), else e. */
    @strictpure def constructedValue(e: AST.Exp): AST.Exp = e match {
      case f: AST.Exp.Invoke if f.ident.id.value == UIF.SysmlConstructorExpression && f.args.size == 2 => f.args(1)
      case _ => e
    }

    @pure def processValue(exp: AST.Exp): ISZ[ir.PropertyValue] = {
      exp match {
        case sel: AST.Exp.Ref =>
          sel.resOpt match {
            case Some(v: AST.ResolvedInfo.EnumElement) =>
              return ISZ(ir.ValueProp(v.name))
            case Some(v: AST.ResolvedInfo.Var) =>
              typeHierarchy.nameMap.get(v.owner :+ v.id) match {
                case Some(i: Info.AttributeUsage) =>
                  i.ast.commonUsageElements.featureValue match {
                    case Some(fv) =>
                      return processValue(fv.exp)
                    case _ =>
                      reportErrorH(exp.posOpt, "Attribute requires a feature value")
                      return ISZ(ir.ValueProp("INVALID"))
                  }
                case x =>
                  halt(s"Infeasible: attribute usages can only refer to other attribute usages but found $x")
              }
            case Some(v: AST.ResolvedInfo.BuiltIn) =>
              v.kind match {
                case AST.ResolvedInfo.BuiltIn.Kind.AsInstanceOf =>
                  sel.asExp match {
                    case AST.Exp.Select(Some(receiver), _, _) => return processValue(receiver)
                    case se =>
                      halt(s"Unexpected application of 'as' on $se")
                  }
                case k => halt(s"Unexpected build in kind: $k")
              }
            case x =>
              halt(s"Unexpected select: $sel: $x")
          }
        case l: AST.Exp.LitB => return ISZ(ir.ValueProp(if (l.value) "true" else "false"))
        case l: AST.Exp.LitString => return ISZ(ir.ValueProp(l.value))
        case l: AST.Exp.LitZ => return ISZ(ir.UnitProp(l.value.string, None()))
        case f: AST.Exp.Invoke =>
          if (UIF.isUif(f.ident.id.value)) {
            f.ident.id.value match {
              case UIF.SysmlUnitExpression =>
                assert (f.args.size == 2, s"Expecting the base exp and its unit exp: ${f.args}")
                val baseExp = f.args(0)
                val unitExp = f.args(1)
                // the literal's numeric value: a decimal such as 1.5[ms] is a LitF64, whose printed
                // form (baseExp.string) R cannot parse (hamr-codegen#12)
                val baseOpt: Option[R] = baseExp match {
                  case l: AST.Exp.LitZ => Some(conversions.Z.toR(l.value))
                  case l: AST.Exp.LitR => Some(l.value)
                  case l: AST.Exp.LitF64 => R(l.value.string)
                  case l: AST.Exp.LitF32 => R(l.value.string)
                  case _ => R(baseExp.string)
                }
                if (baseOpt.isEmpty) {
                  reportErrorH(baseExp.posOpt, s"Expecting a number but found ${baseExp.string}")
                  return ISZ()
                }
                val base: R = baseOpt.get
                unitExp match {
                  case i: AST.Exp.Ref if i.resOpt.nonEmpty =>
                    i.resOpt.get match {
                      case v: AST.ResolvedInfo.Var =>

                        @pure def time(value: R) : ISZ[ir.PropertyValue] = {
                          return ISZ(ir.UnitProp(value = value.string, unit = Some("ps")))
                        }
                        @pure def size(value: R) : ISZ[ir.PropertyValue] = {
                          return ISZ(ir.UnitProp(value = value.string, unit = Some("bits")))
                        }

                        v.owner match {
                          case (ISZ("SI")) =>
                            if (v.id == "s" || v.id == "seconds") {
                              return time(base * R("1.0E12").get)
                            } else if (v.id == "byte") {
                              return size(base * r"8")
                            }
                            else {
                              halt(s"Need to handle $v")
                            }
                          case (ISZ("HAMR_Time_Units")) =>
                            if (v.id == "ps" || v.id == "picoseconds") {
                              return time(base)
                            } else if (v.id == "ns" || v.id == "nanoseconds") {
                              return time(base * R("1.0E3").get)
                            } else if (v.id == "us" || v.id == "microseconds") {
                              return time(base * R("1.0E6").get)
                            } else if (v.id == "ms" || v.id == "milliseconds") {
                              return time(base * R("1.0E9").get)
                            } else if (v.id == "s" || v.id == "seconds") {
                              return time(base * R("1.0E12").get)
                            } else {
                              halt(s"Unexpected duration unit ${v.id}")
                            }
                          case x =>
                            reportErrorH(unitExp.posOpt, st"Unexpected feature value: ${(v.owner, "::")}::${v.id}".render)
                            return ISZ()
                        }
                      case x =>
                        halt(s"Expected unit exp to resolve to a var: $x")
                    }
                  case x =>
                    halt(s"Expected a resolved Ref for the unit exp: $x ${unitExp.posOpt}")
                }
              case UIF.RangeExpression =>
                assert (f.args.size == 2, "Expecting low and high values for range expressions")
                val low = processValue(f.args(0))
                val high = processValue(f.args(1))

                (low(0), high(0)) match {
                  case (lowProp: UnitProp, highProp: UnitProp) =>
                    return ISZ(RangeProp(low = lowProp, high = highProp))
                  case _ =>
                    reportErrorH(exp.posOpt, "The low and high values of a range expression must be unit properties")
                    return ISZ()
                }
              case UIF.SysmlConstructorExpression =>
                // new T(v), e.g. new Timing_Properties::Period(10 [ms]): a property value is its one value argument
                // (args(0) is T)
                if (f.args.size != 2) {
                  reportErrorH(f.posOpt, s"A property value constructed with ${f.args.size - 1} arguments is not supported (expecting one)")
                  return ISZ()
                }
                return processValue(f.args(1))
              case x =>
                reportErrorH(f.posOpt, s"Wasn't expecting UIF: $x")
                return ISZ()
            }
          } else {
            reportErrorH(f.posOpt, s"Unable function: ${f.ident.id.value}")
            return ISZ()
          }
        case _ =>
          halt(s"Unexpected expression: $exp")
      }
    }

    // Builds an ir.Property from a property attribute usage (its resolved type and feature
    // value), when the attribute is a handled AADL Property.  Shared by component-level,
    // port-level, and usage-site property processing.
    def mkProperty(typedOpt: Option[Typed], featureValueOpt: Option[SysmlAst.FeatureValue],
                   posOpt: Option[Position]): Option[ir.Property] = {
      typedOpt match {
        case Some(n: Typed.Name) =>
          typeHierarchy.typeMap.get(n.ids) match {
            case Some(typed) =>
              if (typeHierarchy.poset.isChildOf(ISZ("AADL", "Property"), typed.name) &&
                featureValueOpt.nonEmpty &&
                InstantiateUtil.handledProperties.contains(typed.name)) {

                val fv = featureValueOpt.get
                val propertyValues: ISZ[ir.PropertyValue] = processValue(fv.exp)

                if (InstantiateUtil.validateProperty(typed.name, propertyValues, fv.exp.posOpt, reporter)) {
                  return Some(ir.Property(
                    name = ir.Name(name = ISZ(st"${(typed.name, "::")}".render), pos = posOpt),
                    propertyValues = propertyValues,
                    appliesTo = ISZ()))
                }
              }
            case _ =>
          }
        case _ =>
      }
      return None()
    }

    def processProperties(ti: TypeInfo.PartDefinition): ISZ[ir.Property] = {
      var props: ISZ[ir.Property] = ISZ()
      for (m <- ti.members.attributeUsages.values) {
        mkProperty(m.ast.commonUsageElements.attr.typedOpt, m.ast.commonUsageElements.featureValue, m.posOpt) match {
          case Some(v) => props = props :+ v
          case _ =>
        }
      }
      return props
    }

    // Collects handled AADL properties declared directly among a set of body items --
    // e.g. an attribute redefinition inside a port usage (Ros_Topic_Name, Port_Provenance)
    // or a subcomponent usage (Ros_Namespace).  These are property sources that are not on
    // a part definition and so are not seen by processProperties.
    def bodyItemProperties(definitionBodyItems: ISZ[SysmlAst.DefinitionBodyItem]): ISZ[ir.Property] = {
      var props: ISZ[ir.Property] = ISZ()
      for (b <- definitionBodyItems) {
        b match {
          case au: SysmlAst.AttributeUsage =>
            mkProperty(au.commonUsageElements.attr.typedOpt, au.commonUsageElements.featureValue,
              au.commonUsageElements.attr.posOpt) match {
              case Some(v) => props = props :+ v
              case _ =>
            }
          case _ =>
        }
      }
      return props
    }

    // The simple (last) name a usage redefines (:>>), if any -- e.g. `port :>> joy`
    // yields "joy".
    def redefinedSimpleName(cue: SysmlAst.CommonUsageElements): Option[String] = {
      for (s <- cue.specializations) {
        s match {
          case r: SysmlAst.RedefinitionsSpecialization if r.references.nonEmpty =>
            val ids = r.references(r.references.size - 1).ids
            if (ids.nonEmpty) {
              return Some(ids(ids.size - 1).value)
            }
          case _ =>
        }
      }
      return None()
    }

    // Properties contributed by usage-site port refinements, keyed by the redefined port's
    // simple name -- e.g. `part joy : Joystick { port :>> joy { attribute :>> Ros_Topic_Name = ... } }`.
    // These override the definition's port properties (see mergePortRefinements).
    def usageSitePortProperties(definitionBodyItems: ISZ[SysmlAst.DefinitionBodyItem]): HashSMap[String, ISZ[ir.Property]] = {
      var ret = HashSMap.empty[String, ISZ[ir.Property]]
      for (b <- definitionBodyItems) {
        b match {
          case pu: SysmlAst.PortUsage =>
            redefinedSimpleName(pu.commonUsageElements) match {
              case Some(nm) =>
                val ps = bodyItemProperties(pu.commonUsageElements.definitionBodyItems)
                if (ps.nonEmpty) {
                  ret = ret + nm ~> ps
                }
              case _ =>
            }
          case _ =>
        }
      }
      return ret
    }

    // Applies usage-site port refinements to a component's features: for a matching feature,
    // the refining properties replace any definition-site property of the same name and are
    // added.
    def mergePortRefinements(features: ISZ[ir.Feature], refinements: HashSMap[String, ISZ[ir.Property]]): ISZ[ir.Feature] = {
      // Slang's for-yield body has to be a single expression, so the per-feature match
      // lives in its own def rather than inline in the comprehension.
      def mergeFeature(f: ir.Feature): ir.Feature = {
        f match {
          case fe: ir.FeatureEnd =>
            val simpleName = fe.identifier.name(fe.identifier.name.size - 1)
            refinements.get(simpleName) match {
              case Some(overriding) =>
                val overridingNames = HashSSet.empty[ISZ[String]] ++ (for (p <- overriding) yield p.name.name)
                val kept: ISZ[ir.Property] = for (p <- fe.properties if !overridingNames.contains(p.name.name)) yield p
                return fe(properties = kept ++ overriding)
              case _ => return fe
            }
          case _ => return f
        }
      }

      return for (f <- features) yield mergeFeature(f)
    }

    def getPortUsageDirection(p: SysmlAst.PortUsage): (Option[ir.Direction.Type], Option[ir.Direction.Type]) = {

      val usageDir: Option[Direction.Type] = p.occurrenceUsagePrefix match {
        case b: OccurrenceBasicUsagePrefix => getDirection(b.refPrefix.direction)
        case e: OccurrenceEndUsagePrefix => halt("Infeasible: a port cannot also be a cross feature")
      }

      var featureDir: Option[Direction.Type] = None()
      for (b <- p.commonUsageElements.definitionBodyItems) {
        b match {
          case SysmlAst.ReferenceUsage(prefix, SysmlAst.CommonUsageElements(
            _, _, ISZ(SysmlAst.RedefinitionsSpecialization(ISZ(SysmlAst.Name(ISZ(SysmlAst.Id("type"))))), _), _, _, _)) =>
            featureDir = getDirection(prefix.direction)
          case _ =>
        }
      }

      return (usageDir, featureDir)
    }

    def processConnection(idPath: ISZ[String],
                          connectionName: String,
                          c: Info.ConnectionUsage,
                          features: HashSMap[ISZ[String], ir.FeatureEnd],
                          posOpt: Option[Position]): ir.Connection = {
      val ast = c.ast

      val (src, dst): (ir.EndPoint, ir.EndPoint) = ast.connectorPart match {
        case Some(b: SysmlAst.BinaryConnectorPart) =>

          var srcComponentName: ISZ[String] = idPath
          for (n <- ops.ISZOps(b.src.reference).dropRight(1)) {
            srcComponentName = srcComponentName ++ Util.ids2string(n.ids)
          }
          val srcFeatureName = srcComponentName ++ Util.ids2string(b.src.reference(b.src.reference.lastIndex).ids)
          val srcDirection: Direction.Type = getPortUsageDirection(c.srcAst.get) match {
            case (Some(u), _) => u
            case (_, Some(f)) => f
            case _ => Direction.None
          }
          val src_ = ir.EndPoint(
            component = ir.Name(name = srcComponentName, pos = b.src.reference(0).posOpt),
            feature = Some(ir.Name(srcFeatureName, b.src.reference(0).posOpt)),
            direction = Some(srcDirection)
          )

          var dstComponentName: ISZ[String] = idPath
          for (n <- ops.ISZOps(b.dst.reference).dropRight(1)) {
            dstComponentName = dstComponentName ++ Util.ids2string(n.ids)
          }
          val dstFeatureName = dstComponentName ++ Util.ids2string(b.dst.reference(b.dst.reference.lastIndex).ids)

          val dstDirection: Direction.Type = getPortUsageDirection(c.dstAst.get) match {
            case (Some(u), _) => u
            case (_, Some(f)) => f
            case _ => Direction.None
          }
          val dst_ = ir.EndPoint(
            component = ir.Name(name = dstComponentName, pos = b.dst.reference(0).posOpt),
            feature = Some(ir.Name(dstFeatureName, b.dst.reference(0).posOpt)),
            direction = Some(dstDirection)
          )

          (src_, dst_)
        case _ => halt("Infeasible: only binary connectors are allowed")
      }

      return ir.Connection(
        name = ir.Name(name = idPath :+ connectionName, pos = posOpt),
        src = ISZ(src),
        dst = ISZ(dst),
        kind = ir.ConnectionKind.Port,
        isBiDirectional = F,
        connectionInstances = ISZ(),
        properties = ISZ(),
        uriFrag = "")
    }

    def isValidDatatype(typeName: ISZ[String]): B = {
      return isDatatypeH(typeName) && typeName != InstantiateUtil.AadlDataName
    }

    def isDatatype(t: Typed): B = {
      t match {
        case t: Typed.Name => return isDatatypeH(t.ids)
        case _ => return F
      }
    }

    def isDatatypeH(name: ISZ[String]): B = {

      typeHierarchy.typeMap.get(name) match {
        case Some(p: TypeInfo.PartDefinition) => return isDescendantOf(InstantiateUtil.AadlDataName, p.name)
        case Some(e: TypeInfo.EnumDefinition) if !InstantiateUtil.isAadlAttribute(name) =>
          return T
        case _ => return F
      }
    }

    def getEnumerationDefinition(t: Typed): Option[TypeInfo.EnumDefinition] = {
      t match {
        case t: Typed.Name => return getEnumerationDefinitionH(t.ids)
        case _ => return None()
      }
    }

    def getEnumerationDefinitionH(name: ISZ[String]): Option[TypeInfo.EnumDefinition] = {
      typeHierarchy.typeMap.get(name) match {
        case Some(e: TypeInfo.EnumDefinition) => return Some(e)
        case _ => return None()
      }
    }

    /** The enum def that the AADL data part def name wraps, if it does (it is no struct or array, and has no
      * member but its value and attributes): its value attribute (AADL::Data's value,
      * redefined, or an unnamed usage subsetting it) is typed by an enum def, e.g. `part def Data_Mode :> AADL::Data
      * { attribute :>> value : Mode; }` or `{ :> value : Mode; }`. That is how the AADL working group's Base_Types
      * give a scalar's type (`part def Data_Boolean :> Data { :> value : ScalarValues::Boolean; }`) and how SysML v2
      * types an enumeration (an attribute def): by an attribute feature. Such a part def is that enumeration in AIR (processEnum, named after the enum def), as is the
      * enum def itself where a model types a payload, field or array element by it directly: the older form, which
      * the pilot accepts with a warning (a part feature typed by an attribute def inherits two selfs). */
    def wrappedEnumH(name: ISZ[String]): Option[TypeInfo.EnumDefinition] = {
      typeHierarchy.typeMap.get(name) match {
        case Some(p: TypeInfo.PartDefinition) if isDescendantOf(InstantiateUtil.AadlDataName, p.name) &&
          !InstantiateUtil.isAadlStruct(p, typeHierarchy) && !InstantiateUtil.isAadlArray(p, typeHierarchy) &&
          p.members.partUsages.isEmpty && p.members.referenceUsages.isEmpty &&
          ops.ISZOps(p.members.unnamedUsages).forall((u: Info.UsageInfo) => subsetsValue(u)) =>
          // (a struct, an array, or a data def with members other than its value is no wrapper: it keeps its
          // members)
          // the value attribute (inherited from AADL::Data, typed Base::DataValue, unless redefined), then the
          // unnamed usages subsetting it: the first typed by an enum def
          var candidates: ISZ[Option[Typed]] = ISZ()
          p.members.attributeUsages.get(InstantiateUtil.AadlDataValueId) match {
            case Some(a) => candidates = candidates :+ a.typedOpt
            case _ =>
          }
          p.members.referenceUsages.get(InstantiateUtil.AadlDataValueId) match {
            case Some(r) => candidates = candidates :+ r.typedOpt
            case _ =>
          }
          for (u <- p.members.unnamedUsages if subsetsValue(u)) {
            candidates = candidates :+ u.typedOpt
          }
          for (c <- candidates) {
            c match {
              case Some(t: Typed.Name) =>
                getEnumerationDefinitionH(t.ids) match {
                  case Some(e) => return Some(e)
                  case _ =>
                }
              case _ =>
            }
          }
          return None()
        case _ => return None()
      }
    }

    /** Whether the usage u subsets a feature named value (AADL::Data's value: wrappedEnumH). */
    def subsetsValue(u: Info.UsageInfo): B = {
      for (s <- u.ast.commonUsageElements.specializations) {
        s match {
          case SysmlAst.SubsettingsSpecialization(names) =>
            for (n <- names if n.ids.nonEmpty && n.ids(n.ids.lastIndex).value == InstantiateUtil.AadlDataValueId) {
              return T
            }
          case _ =>
        }
      }
      return F
    }

    /** The classifier name AIR gives the data type name: the name of the enum def it wraps, if it adds no property
      * of its own (enumWrapperOf), else name. */
    def airDatatypeName(name: ISZ[String]): ISZ[String] = {
      enumWrapperOf(name) match {
        case Some((e, ownProperties)) if ownProperties.isEmpty => return e.name
        case _ => return name
      }
    }

    /** For an enum-wrapping AADL data part def (wrappedEnumH): the enum def, and the properties the part def gives
      * beyond AADL::Data's (processProperties); cached, since processProperties reports. A wrapper with no property
      * of its own is its enum def in AIR (its classifier is the enum def's); one with properties is a data type of
      * its own, an enumeration with those properties. */
    def enumWrapperOf(name: ISZ[String]): Option[(TypeInfo.EnumDefinition, ISZ[ir.Property])] = {
      enumWrappers.get(name) match {
        case Some(r) => return r
        case _ =>
      }
      var r: Option[(TypeInfo.EnumDefinition, ISZ[ir.Property])] = None()
      wrappedEnumH(name) match {
        case Some(e) =>
          (typeHierarchy.typeMap.get(name), typeHierarchy.typeMap.get(InstantiateUtil.AadlDataName)) match {
            case (Some(p: TypeInfo.PartDefinition), Some(d: TypeInfo.PartDefinition)) =>
              val base = processProperties(d)
              r = Some((e, for (prop <- processProperties(p) if !ops.ISZOps(base).contains(prop)) yield prop))
            case _ =>
              r = Some((e, ISZ()))
          }
        case _ =>
      }
      enumWrappers = enumWrappers + name ~> r
      return r
    }

    /** Each enum-wrapping data def that AIR names by its enum def (airDatatypeName), with that name (AirNames.toAir:
      * GUMBO annexes may name the wrapper). */
    def enumWrapperRenames(): ISZ[(ISZ[String], ISZ[String])] = {
      var r: ISZ[(ISZ[String], ISZ[String])] = ISZ()
      for (e <- typeHierarchy.typeMap.entries) {
        e._2 match {
          case p: TypeInfo.PartDefinition if isDescendantOf(InstantiateUtil.AadlDataName, p.name) =>
            val n = airDatatypeName(p.name)
            if (n != p.name) {
              r = r :+ ((p.name, n))
            }
          case _ =>
        }
      }
      return r
    }

    /** The data component of an enum-wrapping data def (enumWrapperOf) used at idPath. A GUMBO block on it is an
      * error (checkEnumWrapperGumbo); the component has no annexes. */
    def processEnumWrapper(name: ISZ[String], e: TypeInfo.EnumDefinition, ownProperties: ISZ[ir.Property],
                           idPath: ISZ[String]): ir.Component = {
      checkEnumWrapperGumbo(name, e)
      if (ownProperties.isEmpty) {
        return processEnum(e, idPath)
      }
      return processEnumAs(e = e, classifierName = name, extraProperties = ownProperties, idPath = idPath)
    }

    /** Reports a GUMBO block on enum wrapper name, which wraps e: its own block or one of its ancestors'
      * (gumboBlocks), in any section. AIR has no place for it (a wrapper with no property of its own is e itself
      * there), and GclResolver rejects a GCL subclause on an enumeration. Reported at the wrapper's part def, naming
      * the ancestors a block comes from, once per wrapper (enumWrappersChecked). Only reads the part defs: nothing
      * that a block names is instantiated. */
    def checkEnumWrapperGumbo(name: ISZ[String], e: TypeInfo.EnumDefinition): Unit = {
      if (enumWrappersChecked.contains(name)) {
        return
      }
      enumWrappersChecked = enumWrappersChecked + name
      typeHierarchy.typeMap.get(name) match {
        case Some(p: TypeInfo.PartDefinition) =>
          val blocks = gumboBlocks(p)
          if (blocks.nonEmpty) {
            var inheritedFrom: ISZ[String] = ISZ()
            for (block <- blocks if block._1 != name) {
              val declarer = st"${(block._1, "::")}".render
              if (!ops.ISZOps(inheritedFrom).contains(declarer)) {
                inheritedFrom = inheritedFrom :+ declarer
              }
            }
            val from: String =
              if (inheritedFrom.isEmpty) ""
              else st" (inherited from ${(inheritedFrom, ", ")})".render
            val what = st"A GUMBO block on ${(name, "::")}$from is not supported"
            val why = st"it wraps the enum def ${(e.name, "::")}, and GCL subclauses cannot be attached to enum definitions"
            reportErrorH(p.posOpt, st"$what: $why".render)
          }
        case _ =>
      }
    }

    /** The data component of enum def e used at idPath (named by its last id): an AADL enumeration named after e. */
    def processEnum(e: TypeInfo.EnumDefinition, idPath: ISZ[String]): ir.Component = {
      return processEnumAs(e = e, classifierName = e.name, extraProperties = ISZ(), idPath = idPath)
    }

    /** The data component of an enumeration with e's enumerators, named classifierName, with extraProperties after
      * its representation and enumerators, used at idPath (named by its last id). The data component is made once
      * per classifierName (dataComponents, with the identifier of its first use); each use gets its own identifier. */
    def processEnumAs(e: TypeInfo.EnumDefinition, classifierName: ISZ[String], extraProperties: ISZ[ir.Property],
                      idPath: ISZ[String]): ir.Component = {
      val id: ISZ[String] =
        if (idPath.nonEmpty) ISZ(ops.ISZOps(idPath).last)
        else ISZ()

      dataComponents.get(classifierName) match {
        case Some(c) => return c(identifier = ir.Name(id, None()))
        case _ =>
      }
      val properties: ISZ[ir.Property] = ISZ[ir.Property](
        ir.Property(
          name = ir.Name(ISZ("Data_Model::Data_Representation"), None()),
          propertyValues = ISZ(ir.ValueProp("Enum")),
          appliesTo = ISZ()),
        ir.Property(
          name = ir.Name(ISZ("Data_Model::Enumerators"), None()),
          propertyValues = for (e <- e.elements.keys) yield ir.ValueProp(e),
          appliesTo = ISZ())
      ) ++ extraProperties

      val enumComponent = ir.Component(
        identifier = ir.Name(id, None()),
        category = ir.ComponentCategory.Data,
        classifier = Some(ir.Classifier(st"${(classifierName, "::")}".render)),
        features = ISZ(),
        subComponents = ISZ(),
        connections = ISZ(),
        connectionInstances = ISZ(),
        properties = properties,
        flows = ISZ(),
        modes = ISZ(),
        annexes = ISZ(),
        uriFrag = "")

      dataComponents = dataComponents + classifierName ~> enumComponent

      return enumComponent
    }

    /** Each AADL base type, by its library name (AirNames.libraryName; e.g. the AADL working group's
      * Base_Types::Data_Boolean for AIR's Base_Types::Boolean). */
    def injectAadlBaseTypes(): Unit = {
      for (baseType <- InstantiateUtil.AadlBaseTypeNames) {
        processDatatype(AirNames.libraryName(baseType, (n: ISZ[String]) => typeHierarchy.typeMap.contains(n)), ISZ())
      }
    }

    /** The data component of datatype typeName, or None if typeName is no datatype. A finished component is cached
      * (dataComponents) and returned from there. One asked for again while it is being instantiated (as the
      * Base_Type or a field's type of a type that it holds or that its GUMBO block names) is instantiated again, and
      * the outer instantiation's component replaces the nested one in the cache. While a part def that is no enum
      * wrapper is being instantiated, its outermost instantiation keeps typeName in datatypesInProgress
      * (gumboAnnexes); an enum and an enum wrapper are never in it. */
    def processDatatype(typeName: ISZ[String], idPath: ISZ[String]): Option[ir.Component] = {
      if (dataComponents.contains(typeName)) {
        return dataComponents.get(typeName)
      }

      if (!isDatatypeH(typeName)) {
        return None()
      }

      // an AADL data part def wrapping an enum def is that enumeration (enumWrapperOf)
      enumWrapperOf(typeName) match {
        case Some((e, ownProperties)) => return Some(processEnumWrapper(typeName, e, ownProperties, idPath))
        case _ =>
      }

      typeHierarchy.typeMap.get(typeName) match {
        case Some(p: TypeInfo.PartDefinition) =>
          // the outermost instantiation of typeName records it; a nested one (from the field of a type that a GUMBO
          // block of typeName names) leaves the record to it
          val outermost: B = !datatypesInProgress.contains(typeName)
          if (outermost) {
            datatypesInProgress = datatypesInProgress + typeName
          }
          val v = instantiateComponent(p, T, idPath, p.posOpt)
          if (outermost) {
            datatypesInProgress = datatypesInProgress - typeName
          }
          dataComponents = dataComponents + typeName ~> v
          return Some(v)
        case Some(e: TypeInfo.EnumDefinition) =>
          val v = processEnum(e, idPath)
          dataComponents = dataComponents + typeName ~> v
          return Some(v)
        case _ =>
          halt(st"Infeasible: datatype ${(typeName, "::")} was not resolved".render)
      }
    }

    def allowedDataComponentMembers(parent: TypeInfo.DefinitionTypeInfo, p: Info.UsageInfo): B = {
      assert(isDatatype(parent.tpe))

      p match {
        case i:Info.AttributeUsage =>
          // Allow an attribute redefinition inherited from any ancestor of the
          // datatype (e.g. a property declared on a library wrapper such as
          // HAMR_AADL::Data), in addition to the AADL Data/Component properties.
          if (i.owner == InstantiateUtil.AadlDataName ||
            i.owner == InstantiateUtil.AadlComponentName ||
            isDescendantOf(i.owner, parent.name)) {
            return T
          }
          halt(st"Unexpected attribute usage '${(p.name, "::")}' owned by '${(i.owner, "::")}' on datatype '${(parent.name, "::")}'".render)
        case i =>

          return F
      }
    }

    def isDescendantOf(a: ISZ[String], b: ISZ[String]): B = {
      return ops.ISZOps(typeHierarchy.poset.ancestorsOf(b).elements).contains(a)
    }

    def getPath(posOpt: Option[Position]): Option[Os.Path] = {
      posOpt match {
        case Some(p) =>
          p.uriOpt match {
            case Some(uri) if ops.StringOps(uri).startsWith("file://") =>
              // non mock library file
              return Some(Os.Path.fromUri(uri))
            case _ => return None()
          }
        case _ => return None()
      }
    }

    def reportWarnCond(cond: B, posOpt: Option[Position], message: String): Unit = {
      if (!cond) {
        reportWarnH(posOpt, message)
      }
    }

    def reportWarnH(posOpt: Option[Position], message: String): Unit = {
      val po: Option[Position] = if (posOpt.nonEmpty) posOpt else defaultReporterPos
      reportWarn(po, s"Instantiation Warning: $message", reporter)
    }

    def reportErrorCond(cond: B, posOpt: Option[Position], message: String): Unit = {
      if (!cond) {
        reportErrorH(posOpt, message)
      }
    }

    def reportErrorH(posOpt: Option[Position], message: String): Unit = {
      val po: Option[Position] = if (posOpt.nonEmpty) posOpt else defaultReporterPos
      reportError(po,s"Instantiation Error: $message", reporter)
    }

    return process()
  }

  def reportWarn(posOpt: Option[Position], message: String, reporter: Reporter): Unit = {
    reporter.warn(posOpt, Instantiate.instantiatorKey, s"Instantiation Warning: $message")
  }

  def reportError(posOpt: Option[Position], message: String, reporter: Reporter): Unit = {
    reporter.error(posOpt, Instantiate.instantiatorKey, s"Instantiation Error: $message")
  }
}
