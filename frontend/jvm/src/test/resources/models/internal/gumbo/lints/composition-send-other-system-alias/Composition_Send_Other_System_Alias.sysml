// Negative model: MustSend on the port alias e_in, which is backed by an INCOMING port in sys_impl's composition;
// the subsystem's composition gives the name e_in to an outgoing port, where MustSend is right.  Each system's
// aliases are its own (plan step 31), so sys_impl's MustSend(e_in) is rejected; the resolver used to accept it,
// since it kept the outgoing aliases of every system by name.
// Expected GclResolver lint: "Port alias 'e_in' is backed by an incoming port"
package Composition_Send_Other_System_Alias {
    private import AADL::*;

    part def sys :> AADL::System;

    part def sys_impl :> sys {
        part p1 : Composition_Send_Other_System_Alias::proc_impl;
        part s1 : Composition_Send_Other_System_Alias::sub_impl;

        language "GUMBO" /*{
            composition A {
                components
                  a = p1.t;

                ports
                  e_in = a.r;

                schema {
                  a
                }

                property sends {
                  after a "a sent on e_in":
                    MustSend(e_in);
                }
            }
        }*/
    }

    part def sub :> AADL::System;

    part def sub_impl :> sub {
        part p2 : Composition_Send_Other_System_Alias::sproc_impl;

        language "GUMBO" /*{
            composition B {
                components
                  b = p2.st;

                ports
                  e_in = b.x;

                schema {
                  b
                }

                property sent {
                  after b "b sent on its e_in, or not":
                    MustSend(e_in) | NoSend(e_in);
                }
            }
        }*/
    }

    part def proc :> AADL::Process;

    part def proc_impl :> proc {
        part t : Composition_Send_Other_System_Alias::t;
    }

    part def t :> AADL::Thread {
        in port r : AADL::EventDataPort {
            in :>> type : HAMR_Base_Types::Integer_32;
        }
    }

    part def sproc :> AADL::Process;

    part def sproc_impl :> sproc {
        part st : Composition_Send_Other_System_Alias::st;
    }

    part def st :> AADL::Thread {
        out port x : AADL::EventDataPort {
            out :>> type : HAMR_Base_Types::Integer_32;
        }
    }
}
