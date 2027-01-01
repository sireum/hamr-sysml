// Conversions in composition properties, in a model without arrays.  A property names the composition's aliases,
// whose types the resolver now records while declaring them; before, every conversion but toZ failed there ("'toS16'
// is not a member of type 'S8'", "'toS8' is not a member of type 'Z'").  Covered: a data port alias, a state
// variable alias, an incoming event data port alias (unwrapped inside the conversion), MustSend on an outgoing one
// with a converted value, a quantified variable, a system function's result, an alias reused by a second
// composition, a quantified variable spelled like an event data port alias (it stays the variable), and a subsystem
// whose own composition gives the alias name `a` another type.
package Composition_Conversion {
    private import HAMR::*;

    part def prod_t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port n: DataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        port w: DataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        port e: EventDataPort { out :>> type : HAMR_Base_Types::Integer_16; }
    }

    part def cons_t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port n: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        port w: DataPort { in :>> type : HAMR_Base_Types::Integer_16; }
        port e: EventDataPort { in :>> type : HAMR_Base_Types::Integer_16; }
        language "GUMBO" /*{
            state
                k: HAMR_Base_Types::Integer_8;
        }*/
    }

    part def prod_p :> Process {
        port n: DataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        port w: DataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        port e: EventDataPort { out :>> type : HAMR_Base_Types::Integer_16; }
        part prod: prod_t;
        connection c1: PortConnection connect prod.n to n;
        connection c2: PortConnection connect prod.w to w;
        connection c3: PortConnection connect prod.e to e;
        attribute :>> Domain = 2;
    }

    part def cons_p :> Process {
        port n: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        port w: DataPort { in :>> type : HAMR_Base_Types::Integer_16; }
        port e: EventDataPort { in :>> type : HAMR_Base_Types::Integer_16; }
        part cons: cons_t;
        connection c1: PortConnection connect n to cons.n;
        connection c2: PortConnection connect w to cons.w;
        connection c3: PortConnection connect e to cons.e;
        attribute :>> Domain = 3;
    }

    part def proc_impl :> Processor {
        attribute :>> Frame_Period = 1000[ms];
        attribute :>> Clock_Period = 2[ms];
    }

    // its composition's `a` is an Integer_16 (its component aliases have names of their own: the resolver keeps a
    // component alias name's first binding across systems)
    part def sub_impl :> System {
        part prodp: prod_p;
        part consp: cons_p;
        connection v1: PortConnection connect prodp.w to consp.w;

        language "GUMBO" /*{
            composition inner {
                components
                    sprod = prodp.prod;
                    scons = consp.cons;

                ports
                    a = sprod.w;

                schema {
                    sprod;
                    scons
                }

                property SubWiden "a is an Integer_16 here" {
                    after sprod "trivially":
                        a.toS32 >= -32768 [i32];
                }
            }
        }*/
    }

    part def top_impl :> System {
        part proc: proc_impl;
        part prodp: prod_p;
        part consp: cons_p;
        part sub: sub_impl;
        connection v1: PortConnection connect prodp.n to consp.n;
        connection v2: PortConnection connect prodp.e to consp.e;
        allocation b0: Deployment_Properties::Actual_Processor_Binding
            allocate prodp to proc;
        allocation b1: Deployment_Properties::Actual_Processor_Binding
            allocate consp to proc;

        language "GUMBO" /*{
            functions
                def small(k: HAMR_Base_Types::Integer_8): HAMR_Base_Types::Boolean :=
                    k <= 10 [i8];
                def same(k: HAMR_Base_Types::Integer_8): HAMR_Base_Types::Integer_8 :=
                    k;

            composition nominal {
                components
                    prod = prodp.prod;
                    cons = consp.cons;

                ports
                    a = prod.n;
                    e_out = prod.e;
                    e_in = cons.e;

                state
                    k = cons.k;

                schema {
                    prod;
                    cons
                }

                property TopWiden "a is an Integer_8 here" {
                    after prod "trivially":
                        a.toS16 >= -128 [i16];
                }

                property StVar "a state variable alias" {
                    after cons "trivially":
                        k.toS32 >= -128 [i32];
                }

                property EvIn "an incoming event data port alias" {
                    after cons "trivially":
                        HasEvent(e_in) implies (e_in.toS32 >= -32768 [i32]);
                }

                property EvOut "MustSend with a converted value" {
                    after prod "trivially":
                        MustSend(e_out, a.toS16);
                }

                property Binder "a quantified variable" {
                    after prod "trivially":
                        (0 .. 2) -> forAll {in j; small((j + 1).toS8)};
                }

                property SysFn "a system function's result" {
                    after prod "trivially":
                        same(a).toS32 >= -128 [i32];
                }

                property Shadow "a quantified variable spelled like an event data port alias" {
                    after cons "trivially":
                        (0 .. 2) -> forAll {in e_in; small((e_in + 1).toS8)};
                }
            }

            composition other {
                components
                    prod = prodp.prod;
                    cons = consp.cons;

                ports
                    a = prod.n;

                schema {
                    prod;
                    cons
                }

                property Reuse "a, reused by a second composition" {
                    after prod "trivially":
                        a.toS64 >= -128 [i64];
                }
            }
        }*/
    }
}
