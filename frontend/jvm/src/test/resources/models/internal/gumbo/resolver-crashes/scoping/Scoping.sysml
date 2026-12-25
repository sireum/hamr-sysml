// Function result types and quantifier scope in the index rewriter: once, a function call kept only
// a record's or array's result type (id8(a).toS16 failed), and a binder shadowed a name in its own
// bounds; a typed binder was always taken for a Z.
package Scoping {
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
                assume scalarResult "a conversion of a scalar function result":
                    id8(a).toS16 >= 0 [i16];
                assume boundsScope "the bound reads the port a, the body the binder a":
                    (0 .. a.toZ) -> forAll {in a; a >= 0};
                assume typedBinder "an S8 binder's conversion":
                    (0 [i8] .. 3 [i8]) -> forAll {in j; j.toS16 >= 0 [i16]};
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
