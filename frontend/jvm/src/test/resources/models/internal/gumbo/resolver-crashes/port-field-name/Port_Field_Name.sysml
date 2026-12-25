// A port named like a record field that is indexed elsewhere: the resolver once crashed
// ("Can only produce object of type Exp.Ident").
package Port_Field_Name {
    private import HAMR::*;

    part def Arr :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
        attribute :>> Dimensions = 4;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def Rec_i :> Struct {
        part vals: Arr;
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port vals: DataPort { in :>> type : Arr; }
        port r: DataPort { in :>> type : Rec_i; }
        language "GUMBO" /*{
            compute
                assume fieldNotPort "r.vals is the field, not the port vals":
                    r.vals#(0) == vals#(1);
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
