// Negative model: GUMBO blocks on enum-wrapping data defs (a data def whose only member is a value typed by an enum
// def).  The front end dropped them without a message; AIR has no place for them (a wrapper with no property of its
// own is its enum def there) and GclResolver rejects a GCL subclause on an enumeration, so each used wrapper with a
// block, its own or an ancestor's, in any section, is now one error at its part def: Data_E (no property of its own),
// Named_E (a property of its own), Data_F (a block inherited from Tagged), Fn_E (functions only, naming its own
// type), St_E (a state variable only, of its own type).  Both systems use every wrapper; each is reported once.
// Unused_E is not used: no error.  Ref_E is named only in Fn_E's and St_E's blocks: no error either, since the check
// does not instantiate what a rejected block names.
package Enum_Wrapper_Gumbo {
    private import HAMR::*;

    enum def E { enum A; enum B; }

    part def Data_E :> Data {
        :> value : E;

        language "GUMBO" /*{
            invariants
                inv OnPlain "a data invariant on a wrapper with no property of its own":
                    true;
        }*/
    }

    part def Named_E :> Data {
        attribute :>> value : E;
        attribute :>> Native_Name = "pkg/msg/E";

        language "GUMBO" /*{
            invariants
                inv OnNamed "a data invariant on a wrapper with a property of its own":
                    true;
        }*/
    }

    part def Tagged :> Data {
        language "GUMBO" /*{
            invariants
                inv Inherited "a data invariant that Data_F inherits":
                    true;
        }*/
    }

    part def Data_F :> Tagged {
        :> value : E;
    }

    part def Fn_E :> Data {
        :> value : E;

        language "GUMBO" /*{
            functions
                def same(x: Fn_E): Fn_E := x;
                def other(x: Fn_E, r: Ref_E): Fn_E := x;
        }*/
    }

    part def St_E :> Data {
        :> value : E;

        language "GUMBO" /*{
            state
                s: St_E;
                r: Ref_E;
        }*/
    }

    part def Unused_E :> Data {
        :> value : E;

        language "GUMBO" /*{
            invariants
                inv NotUsed "a data invariant on a wrapper that no one uses":
                    true;
        }*/
    }

    part def Ref_E :> Data {
        :> value : E;

        language "GUMBO" /*{
            invariants
                inv OnlyNamed "a data invariant on a wrapper that only rejected blocks name":
                    true;
        }*/
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port a: DataPort { in :>> type : Data_E; }
        port b: DataPort { in :>> type : Named_E; }
        port c: DataPort { in :>> type : Data_F; }
        port d: DataPort { in :>> type : Fn_E; }
        port e: DataPort { in :>> type : St_E; }
    }

    part def p :> Process {
        part tt: t;
        attribute :>> Domain = 2;
    }

    part def proc_impl :> Processor {
        attribute :>> Frame_Period = 1000[ms];
        attribute :>> Clock_Period = 2[ms];
    }

    part def first_impl :> System {
        part proc: proc_impl;
        part pp: p;
        allocation b0: Deployment_Properties::Actual_Processor_Binding
            allocate pp to proc;
    }

    part def second_impl :> System {
        part proc: proc_impl;
        part pp: p;
        allocation b0: Deployment_Properties::Actual_Processor_Binding
            allocate pp to proc;
    }
}
