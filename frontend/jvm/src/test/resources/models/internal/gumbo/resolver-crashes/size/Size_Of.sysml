// size(x) of an array port and of a String port: the resolver once crashed (None.get) on these.
package Size_Of {
    private import HAMR::*;

    part def Arr :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
        attribute :>> Dimensions = 4;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port arr: DataPort { in :>> type : Arr; }
        port nm: DataPort { in :>> type : HAMR_Base_Types::String; }
        language "GUMBO" /*{
            compute
                assume arrSize "the size of an array":
                    size(arr) == 4;
                assume strSize "the size of a String":
                    size(nm) >= 0;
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
