// In(x) indexed inside a datatype invariant: the index rewriter once halted ("java.lang.Error").
package Halt_Invariant {
    private import HAMR::*;

    part def Arr :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
        attribute :>> Dimensions = 4;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def C_i :> Struct {
        part cells: Arr;
        language "GUMBO" /*{
            invariants
                inv inInv "In(...) has no meaning in an invariant":
                    In(cells)#(0) >= 0 [i8];
        }*/
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port a: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        port c: DataPort { in :>> type : C_i; }
    }

    part def p :> Process {
        part tt: t;
        attribute :>> Domain = 2;
    }

    part def proc_impl :> Processor {
        attribute :>> Frame_Period = 1000[ms];
        attribute :>> Clock_Period = 2[ms];
    }

    part def top_impl :> System {
        part proc: proc_impl;
        part pp: p;
        allocation b0: Deployment_Properties::Actual_Processor_Binding
            allocate pp to proc;
    }
}
