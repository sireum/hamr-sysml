// Filters whose conditions need more of the evaluator: select and collect (not model-level evaluable: their bodies'
// parameters have featuring types, so the filters exclude everything), arithmetic an operator function does not define
// (no result), division by -0.0 (no result, as by 0.0), null.
package Expressions {
	private import ScalarValues::*;

	part def V {
		part a;
	}
	part v : V;

	package Select {
		public import v::*;
		filter ((1, 2, 3)->ControlFunctions::select {in x : Integer; x > 1})#(1) == 2;
	}
	package Collect {
		public import v::*;
		filter ((1, 2)->ControlFunctions::collect {in x : Integer; x * 10})#(2) == 20;
	}
	package Undefined {
		public import v::*;
		filter "a" - "b" != "c";
	}
	package NegativeZero {
		public import v::*;
		filter 1.0 / -0.0 == null;
	}
	package UnaryUndefined {
		public import v::*;
		filter not (DataFunctions::'*'(2) == 2);
	}

	alias aSelect for Select::a;
	alias aCollect for Collect::a;
	alias aUndefined for Undefined::a;
	alias aNegativeZero for NegativeZero::a;
	alias aUnaryUndefined for UnaryUndefined::a;
}
