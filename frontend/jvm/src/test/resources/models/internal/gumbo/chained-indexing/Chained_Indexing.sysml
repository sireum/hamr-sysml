// Chained GUMBO indexing: x#(i)#(j) is x(i)(j) and x#(i).f#(j) is x(i).f(j). The AST builder
// once indexed the base expression each time (x(j)), which type checks for neither clause here.
// Also indexed ports inside a function call, MustSend's value and a quantifier: the resolver once
// dropped their api. receivers or left their indices without the index helper.
package Chained_Indexing {
    private import HAMR::*;

    part def Row :> Array {
        part :>> Base_Type : HAMR_Base_Types::Integer_8;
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
        port o: EventDataPort { out :>> type : HAMR_Base_Types::Integer_8; }
        port a: DataPort { in :>> type : HAMR_Base_Types::Integer_8; }
        port e: EventDataPort { in :>> type : Row; }
        language "GUMBO" /*{
            state
                k: HAMR_Base_Types::Integer_32;
            functions
                def getRow(x: Row): Row := x;
                def getCell(x: Cell_i): Cell_i := x;
                def getCellK(x: Cell_i, y: HAMR_Base_Types::Integer_8): Cell_i := x;
                // a parameter named like the port g: the parameter's type (Row) applies
                def byParam(g: Row): HAMR_Base_Types::Boolean := g#(0) >= -128 [i8];
            compute
                modifies k;
                assume chained "an array of arrays":
                    g#(1)#(2) >= -128 [i8];
                assume chainedField "a field of an element, indexed":
                    c#(1).cells#(2) >= -128 [i8];
                assume bracket "GUMBO's x[i], chained":
                    g[1][2] >= -128 [i8];
                assume mixed "x#(i) then x[j]":
                    g#(1)[2] >= -128 [i8];
                assume viaFn "an indexed function result, its argument indexed":
                    getRow(g#(1))#(2) >= -128 [i8];
                assume viaFnField "a field of a function result, its argument indexed":
                    getCell(c#(1)).cells#(2) >= -128 [i8];
                assume viaFnLast "a function result's field, its last argument a port":
                    getCellK(c#(1), a).cells#(2) >= -128 [i8];
                assume shadow "a function parameter named like a port":
                    byParam(g#(1));
                assume twoQuants "two quantifiers binding the same name":
                    ((0 .. 1) -> forAll {in i; g#(i)#(0) >= -128 [i8]}) and ((0 .. 2) -> forAll {in i; g#(0)#(i) >= -128 [i8]});
                assume stateIdx "a data port indexed by state, in an assume":
                    g#(k.toZ)#(0) >= -128 [i8];
                assume eventIdx "an event-data port indexed by state, in an assume":
                    e#(k.toZ) >= -128 [i8];
                assume sizeElem "the size of an element":
                    size(g#(1)) == 3;
                assume inQuant "chained indexing in a quantifier":
                    (0 .. 1) -> forAll {in i; g#(i)#(0) >= -128 [i8]};
                guarantee sendIdx "MustSend with an indexed value":
                    MustSend(o, g#(1)#(2));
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
