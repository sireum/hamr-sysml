// Negative model: a state variable alias whose path names no component of the system.
// Expected GclResolver error, with the path as the composition writes it:
// "Could not resolve state var alias 'c' to a component at path nothere.t"
package Composition_Unresolved_State_Var_Alias {
    private import AADL::*;

    part def sys :> AADL::System;

    part def sys_impl :> sys {
        part p1 : Composition_Unresolved_State_Var_Alias::proc_impl;

        language "GUMBO" /*{
            composition A {
                components
                  a = p1.t;

                state
                  c = nothere.t.count;

                schema {
                  a
                }
            }
        }*/
    }

    part def proc :> AADL::Process;

    part def proc_impl :> proc {
        part t : Composition_Unresolved_State_Var_Alias::t;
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
