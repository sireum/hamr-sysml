// Negative model: a state variable alias whose component exists but declares no such state variable.
// Expected GclResolver error, with the path relative to the system:
// "Could not find state variable 'nothere' on component at path p1.t"
package Composition_Missing_State_Var {
    private import AADL::*;

    part def sys :> AADL::System;

    part def sys_impl :> sys {
        part p1 : Composition_Missing_State_Var::proc_impl;

        language "GUMBO" /*{
            composition A {
                components
                  a = p1.t;

                state
                  c = a.nothere;

                schema {
                  a
                }
            }
        }*/
    }

    part def proc :> AADL::Process;

    part def proc_impl :> proc {
        part t : Composition_Missing_State_Var::t;
    }

    part def t :> AADL::Thread {
        out port o : AADL::DataPort {
            out :>> type : HAMR_Base_Types::Boolean;
        }
        language "GUMBO" /*{
            state
              count: HAMR_Base_Types::Integer_32;

            initialize
              modifies count;

              guarantee initCount:
                count == 0 [i32];
        }*/
    }
}
