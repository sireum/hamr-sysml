// Composition aliases of two systems (plan step 31): the subsystem's composition reuses Top's component alias
// name `prod` for a thread of its own, and gives the port alias names `a` and `e_out` the other kind of port (`a`
// is a data port alias in Top and an event data port alias in the subsystem, `e_out` the reverse).  Each system's
// aliases are its own: a port alias path resolves through its own system's component aliases, and only a
// system's own event data port aliases are unwrapped (`alias.get`).  The resolver used to keep a component alias
// name's first binding and the event data port alias names of every system, so Top's `a = prod.n` resolved
// through the subsystem's `prod` ("Could not resolve port alias 'a' to a port at path sub.sprodp.sprod.n").
package Composition_Per_System {
    private import HAMR::*;

    part def prod_t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port n: DataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        port e: EventDataPort { out :>> type : HAMR_Base_Types::Integer_16; }
    }

    part def prod_p :> Process {
        port n: DataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        port e: EventDataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        part prod: prod_t;
        connection c1: PortConnection connect prod.n to n;
        connection c2: PortConnection connect prod.e to e;
        attribute :>> Domain = 2;
    }

    // the subsystem's thread: no port named n
    part def sprod_t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port z: DataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        port e: EventDataPort { out :>> type : HAMR_Base_Types::Integer_16; }
    }

    part def sprod_p :> Process {
        port z: DataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        port e: EventDataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        part sprod: sprod_t;
        connection c1: PortConnection connect sprod.z to z;
        connection c2: PortConnection connect sprod.e to e;
        attribute :>> Domain = 3;
    }

    part def proc_impl :> Processor {
        attribute :>> Frame_Period = 1000[ms];
        attribute :>> Clock_Period = 2[ms];
    }

    part def sub_impl :> System {
        part sprodp: sprod_p;

        language "GUMBO" /*{
            composition inner {
                components
                    prod = sprodp.sprod;

                ports
                    a = prod.e;
                    e_out = prod.z;

                schema {
                    prod
                }

                property SubA "a is an event data port alias here" {
                    after prod "trivially":
                        HasEvent(a) implies (a.toS32 >= -32768 [i32]);
                }

                property SubEOut "e_out is a data port alias here" {
                    after prod "trivially":
                        e_out.toS32 >= -32768 [i32];
                }
            }
        }*/
    }

    part def top_impl :> System {
        part proc: proc_impl;
        part prodp: prod_p;
        part sub: sub_impl;
        allocation b0: Deployment_Properties::Actual_Processor_Binding
            allocate prodp to proc;
        allocation b1: Deployment_Properties::Actual_Processor_Binding
            allocate sub.sprodp to proc;

        language "GUMBO" /*{
            composition nominal {
                components
                    prod = prodp.prod;

                ports
                    a = prod.n;
                    e_out = prod.e;

                schema {
                    prod
                }

                property TopA "a is a data port alias here" {
                    after prod "trivially":
                        a.toS16 >= -128 [i16];
                }

                property TopEOut "e_out is an event data port alias here" {
                    after prod "trivially":
                        MustSend(e_out, a.toS16);
                }
            }
        }*/
    }
}
