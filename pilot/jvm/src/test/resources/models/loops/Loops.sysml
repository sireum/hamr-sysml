// For loops: the loop variable redefines the library's loop variable and subsets the sequence parameter
// (ForLoopActionUsageAdapter.transformLoopVariable), and becomes protected.
package Loops {
	private import ScalarValues::*;

	part def Wheel {
		attribute pressure : Real;
	}

	action def CheckAll {
		in wheels : Wheel[*];
		for w : Wheel in wheels {
			action check {
				in pressure : Real = w.pressure;
			}
		}
		for i in (1, 2, 3) {
			action count;
		}
	}
}
