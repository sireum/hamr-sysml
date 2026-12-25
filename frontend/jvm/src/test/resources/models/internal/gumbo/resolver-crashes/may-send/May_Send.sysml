// MaySend(p): the resolver once reported only an opaque Slang type error.
package May_Send {
    private import HAMR::*;

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Sporadic;
        port i: EventDataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        port o: EventDataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        language "GUMBO" /*{
            compute
                guarantee maySend "MaySend":
                    MaySend(o);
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
