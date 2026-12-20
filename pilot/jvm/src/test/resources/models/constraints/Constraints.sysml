// Assert constraints in an action, a calculation and a constraint definition
// (AssertConstraintUsageAdapter.isBehaviorOwned), and nested constraints. (The pilot's validator rejects an assert
// constraint owned by a part definition: "A constraint must be typed by one constraint definition".)
package Constraints {
	private import ScalarValues::*;

	constraint def Positive {
		in x : Real;
		x > 0.0
	}

	action def Act {
		in x : Real;
		assert constraint p1 : Positive { in x = Act::x; }
		action step;
	}

	calc def Double {
		in x : Real;
		assert constraint p2 : Positive { in x = Double::x; }
		return : Real = 2.0 * x;
	}

	constraint def Both {
		in x : Real;
		assert constraint p3 : Positive { in x = Both::x; }
		constraint p4 : Positive { in x = Both::x; }
		p4
	}
}
