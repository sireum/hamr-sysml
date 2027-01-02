// GUMBO subclauses of data types that name their own type (a function's parameter and result, a state variable) or
// a type that holds it: the front end instantiated the type again for each, until the stack overflowed (a struct's
// before plan step 32; an array's since its block is kept; found by Codex's review).  Each is now the resolver's
// positioned error: a data invariant on an array type is not supported, and a data component has no GUMBO methods.
// The thread's port of Reading comes first, so Temps is reached through Reading's field.
package Self_Typed_Subclause {
    private import HAMR::*;

    part def Temps :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_32;
        attribute :>> Dimensions = 3;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;

        language "GUMBO" /*{
            state
                s: Temps;
            functions
                def identity(x: Temps): Temps := x;
                def firstOf(r: Reading): Temps := r.temps;
            invariants
                inv I: true;
        }*/
    }

    part def Reading :> Struct {
        part temps : Temps;
    }

    part def St :> Struct {
        part n : HAMR_Base_Types::Integer_32;

        language "GUMBO" /*{
            functions
                def same(x: St): St := x;
            invariants
                inv J: true;
        }*/
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port r: DataPort { in :>> type : Reading; }
        port st: DataPort { in :>> type : St; }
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
