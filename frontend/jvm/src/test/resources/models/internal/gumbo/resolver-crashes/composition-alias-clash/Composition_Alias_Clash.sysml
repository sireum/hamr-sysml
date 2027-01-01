// A composition alias named like one of its system's GUMBO functions.  The resolver declares the functions first
// and once skipped the alias silently, so a property naming it resolved to the function; now the clash is a
// positioned error.
package Composition_Alias_Clash {
    private import HAMR::*;

    part def prod_t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port n: DataPort { out :>> type : HAMR_Base_Types::Integer_8; }
    }

    part def cons_t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port n: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
    }

    part def prod_p :> Process {
        port n: DataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        part prod: prod_t;
        connection c1: PortConnection connect prod.n to n;
        attribute :>> Domain = 2;
    }

    part def cons_p :> Process {
        port n: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        part cons: cons_t;
        connection c1: PortConnection connect n to cons.n;
        attribute :>> Domain = 3;
    }

    part def proc_impl :> Processor {
        attribute :>> Frame_Period = 1000[ms];
        attribute :>> Clock_Period = 2[ms];
    }

    part def top_impl :> System {
        part proc: proc_impl;
        part prodp: prod_p;
        part consp: cons_p;
        connection v1: PortConnection connect prodp.n to consp.n;
        allocation b0: Deployment_Properties::Actual_Processor_Binding
            allocate prodp to proc;
        allocation b1: Deployment_Properties::Actual_Processor_Binding
            allocate consp to proc;

        language "GUMBO" /*{
            functions
                def level(k: HAMR_Base_Types::Integer_8): HAMR_Base_Types::Integer_8 :=
                    k;

            composition nominal {
                components
                    prod = prodp.prod;
                    cons = consp.cons;

                ports
                    level = prod.n;

                schema {
                    prod;
                    cons
                }

                property Low "level, the alias or the function" {
                    after prod "trivially":
                        level >= -128 [i8];
                }
            }
        }*/
    }
}
