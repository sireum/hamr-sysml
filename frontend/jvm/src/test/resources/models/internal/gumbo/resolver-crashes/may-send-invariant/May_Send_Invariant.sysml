// MaySend in a datatype invariant only: the resolver once reported an opaque Slang type error.
package May_Send_Invariant {
    private import HAMR::*;

    part def D_i :> Struct {
        part f: HAMR_Base_Types::Integer_8;
        language "GUMBO" /*{
            invariants
                inv dMay "MaySend in a datatype invariant":
                    MaySend(f);
        }*/
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Sporadic;
        port i: EventDataPort { in :>> type : D_i; }
        port o: EventDataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        language "GUMBO" /*{
            compute
                guarantee g0 "true":
                    true;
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
