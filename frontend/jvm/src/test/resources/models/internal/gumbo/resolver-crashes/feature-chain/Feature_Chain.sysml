// Two features after an index (x#(i).f.g): the SysML AST builder once halted.
package Feature_Chain {
    private import HAMR::*;

    part def Arr :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
        attribute :>> Dimensions = 4;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def In_i :> Struct {
        part v: HAMR_Base_Types::Integer_8;
    }

    part def Out_i :> Struct {
        part inner: In_i;
    }

    part def Outs :> Array {
        part :>> Base_Type : Out_i;
        attribute :>> Dimensions = 2;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port os: DataPort { in :>> type : Outs; }
        port arr: DataPort { in :>> type : Arr; }
        language "GUMBO" /*{
            compute
                assume twoFeatures "two features after an index":
                    os#(1).inner.v >= -128 [i8];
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
