// Negative model: a GUMBO data invariant on an AADL Array part def.  Data invariants on array types are not
// supported; the front end used to drop an Array part def's GUMBO block without a message, so the invariant was
// silently lost.  It now keeps the block as the array's GUMBO annex, as an AADL model has it.
// Expected GclResolver error, at the Array part def: "A data invariant on the array type Array_Invariant::Temps
// is not supported; put it on a record that holds the array"
package Array_Invariant {
    private import HAMR::*;

    part def Temps :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_32;
        attribute :>> Dimensions = 3;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;

        language "GUMBO" /*{
            invariants
                inv NonNeg "an invariant on the array type itself":
                    true;
        }*/
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port temps: DataPort { in :>> type : Temps; }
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
