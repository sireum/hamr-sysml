// MustSend(o, ev) with an event port as the value, in a model with a bounded array: the resolver
// once halted ("Need to handle user accessing event ports").
package Must_Send_Event {
    private import HAMR::*;

    part def Arr :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
        attribute :>> Dimensions = 4;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Sporadic;
        port arr: DataPort { in :>> type : Arr; }
        in port ev: EventPort;
        port o: EventDataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        language "GUMBO" /*{
            compute
                guarantee sendEvent "an event port as MustSend's value":
                    MustSend(o, ev);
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
