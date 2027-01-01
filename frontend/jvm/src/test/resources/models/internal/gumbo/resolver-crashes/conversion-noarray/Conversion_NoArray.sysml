// Conversions in a model without arrays: a library function body converts a quantified variable
// (`(j + 1).toS32`) and a thread's assumes convert a port and a quantified variable.  The resolver once wrote
// conversions only in a model with a bounded array type, so these failed with "'toS32' is not a member of type
// 'Z'": the library's first, in the front end's System_Instance model, where every library is resolved too.
package Conversion_NoArray {
    private import HAMR::*;

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port v: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        language "GUMBO" /*{
            compute
                assume widen "a port's widening":
                    v.toS16 >= -128 [i16];
                assume binder "a quantified variable's conversion as a library call's argument":
                    (0 .. 2) -> forAll {in j; Conversion_NoArray_Lib::GUMBO__Library::small((j + 1).toS32)};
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

package Conversion_NoArray_Lib {
    private import HAMR::*;

    language "GUMBO" /*{
        library

        functions
            def small(k: HAMR_Base_Types::Integer_32): HAMR_Base_Types::Boolean :=
                k <= 10 [i32];
            def allSmall(n: HAMR_Base_Types::Integer_8): HAMR_Base_Types::Boolean :=
                (0 .. 2) -> forAll {in j; small((j + 1).toS32)};
    }*/
}
