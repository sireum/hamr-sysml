// Package filters (Package.includeAsMember, evaluated by the model-level evaluator): which imported names resolve.
package Filters {
	private import ScalarValues::*;

	metadata def Safety {
		attribute isMandatory : Boolean;
		attribute level : Integer;
	}
	metadata def Security;

	part def Vehicle {
		part brakes { @Safety { isMandatory = true; level = 3; } }
		part airbag { @Safety { isMandatory = false; level = 2; } }
		part lock { @Security; }
		part radio;
	}
	part vehicle : Vehicle;

	package Mandatory {
		public import vehicle::**[@Safety and (as Safety).isMandatory];
	}
	package SafetyOrSecurity {
		public import vehicle::**[@Safety or @Security];
	}
	package NotSafety {
		public import vehicle::**[not (@Safety)];
	}
	package HighLevel {
		public import vehicle::**[@Safety and (as Safety).level >= 3];
	}
	package Parts {
		public import vehicle::**;
		filter @SysML::PartUsage;
	}
	package Arithmetic {
		public import vehicle::**;
		filter 1 + 2 * 3 == 7 and "ab" < "b" and 7 % 4 == 3 and 2 ** 3 > 7.5;
	}
	package Nothing {
		public import vehicle::**[false];
	}
	package Typo {
		public import vehicle::**[@Safety and (as Safety).isMandatory.nope];
	}

	alias m1 for Mandatory::brakes;
	alias m2 for Mandatory::airbag;
	alias s1 for SafetyOrSecurity::lock;
	alias s2 for SafetyOrSecurity::radio;
	alias n1 for NotSafety::radio;
	alias n2 for NotSafety::brakes;
	alias h1 for HighLevel::brakes;
	alias h2 for HighLevel::airbag;
	alias p1 for Parts::radio;
	alias a1 for Arithmetic::radio;
	alias z1 for Nothing::radio;
	alias t1 for Typo::brakes;
}
