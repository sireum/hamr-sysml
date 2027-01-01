// Negative model: a port alias, reached through a component alias, whose path names no port.
// Expected GclResolver error, with the component alias resolved and the path relative to the system:
// "Could not resolve port alias 'v' to a port at path p1.t.nothere"
package Composition_Unresolved_Port_Alias {
    private import AADL::*;

    part def sys :> AADL::System;

    part def sys_impl :> sys {
        part p1 : Composition_Unresolved_Port_Alias::proc_impl;

        language "GUMBO" /*{
            composition A {
                components
                  a = p1.t;

                ports
                  v = a.nothere;

                schema {
                  a
                }
            }
        }*/
    }

    part def proc :> AADL::Process;

    part def proc_impl :> proc {
        part t : Composition_Unresolved_Port_Alias::t;
    }

    part def t :> AADL::Thread {
        out port o : AADL::DataPort {
            out :>> type : HAMR_Base_Types::Boolean;
        }
    }
}
