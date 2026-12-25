// Indexing a function result that is not an array: the index rewriter once halted.
package Halt_Fn_Index {
    private import HAMR::*;

    part def Arr :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
        attribute :>> Dimensions = 4;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port a: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        port arr: DataPort { in :>> type : Arr; }
        language "GUMBO" /*{
            functions
                def id8(x: HAMR_Base_Types::Integer_8): HAMR_Base_Types::Integer_8 := x;
            compute
                assume fnIndex "a scalar function result, indexed":
                    id8(a)#(0) >= 0 [i8];
        }*/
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
