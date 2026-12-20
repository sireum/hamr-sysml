// Semantic metadata (TypeAdapter.getBaseTypes): user-defined keywords whose base types are found by evaluating
// "meta" and "as" expressions, on definitions and usages.
package BaseTypes {
	part def System;
	part systems : System[*];
	port def Service;
	port services : Service[*];

	metadata def <system> SystemMetadata :> Metaobjects::SemanticMetadata {
		:>> baseType = systems meta SysML::PartUsage;
	}
	metadata def <service> ServiceMetadata :> Metaobjects::SemanticMetadata {
		:>> baseType = services meta SysML::PortUsage;
	}
	metadata def <sysdef> SystemDefMetadata :> Metaobjects::SemanticMetadata {
		:>> baseType = System meta SysML::PartDefinition;
	}
	metadata def <cast> CastMetadata :> Metaobjects::SemanticMetadata {
		:>> baseType = systems as SysML::Usage;
	}

	#sysdef part def Server {
		#service port api;
	}
	#system part server : Server {
		#service port admin;
	}
	#cast part other;
	// a usage keeps only base types that are features (FeatureAdapter.getBaseTypes): none from a definition
	#sysdef part another;

	alias apiAlias for Server::api;
	alias adminAlias for server::admin;
}
