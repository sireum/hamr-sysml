// Chained GUMBO indexing: x#(i)#(j) is x(i)(j) and x#(i).f#(j) is x(i).f(j). The AST builder
// once indexed the base expression each time (x(j)), which type checks for neither clause here.
package Chained_Indexing {
    private import HAMR::*;

    part def Row :> Array {
        part :>> Base_Type : Base_Types::Integer_8;
        attribute :>> Dimensions = 3;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def Grid :> Array {
        part :>> Base_Type : Row;
        attribute :>> Dimensions = 2;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def Cell_i :> Struct {
        part cells: Row;
    }

    part def Cells :> Array {
        part :>> Base_Type : Cell_i;
        attribute :>> Dimensions = 2;
        attribute :>> Array_Size_Kind = Array_Size_Kinds::Fixed;
    }

    part def t :> Thread {
        attribute :>> Dispatch_Protocol = Periodic;
        attribute :>> Period = 1[s];
        port g: DataPort { in :>> type : Grid; }
        port c: DataPort { in :>> type : Cells; }
        language "GUMBO" /*{
            compute
                assume chained "an array of arrays":
                    g#(1)#(2) >= -128 [i8];
                assume chainedField "a field of an element, indexed":
                    c#(1).cells#(2) >= -128 [i8];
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
