// Negative model: a component alias whose path names no component of the system.
// Expected GclResolver error, with the path as the composition writes it:
// "Component alias 'oi' does not resolve to a valid component at path p1.nothere"
package Composition_Unresolved_Component_Alias {
    private import AADL::*;

    part def sys :> AADL::System;

    part def sys_impl :> sys {
        part p1 : Composition_Unresolved_Component_Alias::proc_impl;

        language "GUMBO" /*{
            composition A {
                components
                  a = p1.t;
                  oi = p1.nothere;

                schema {
                  a
                }
            }
        }*/
    }

    part def proc :> AADL::Process;

    part def proc_impl :> proc {
        part t : Composition_Unresolved_Component_Alias::t;
    }

    part def t :> AADL::Thread {
        out port o : AADL::DataPort {
            out :>> type : HAMR_Base_Types::Boolean;
        }
    }
}
