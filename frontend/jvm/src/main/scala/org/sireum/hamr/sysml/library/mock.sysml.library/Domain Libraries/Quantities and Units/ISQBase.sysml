standard library package ISQBase {

    abstract attribute def UnitConversion;

    abstract attribute def MeasurementUnit {
     attribute unitConversion : UnitConversion;
    }

    abstract attribute def SimpleUnit :> MeasurementUnit;

    attribute def DurationValue {
        attribute num: ScalarValues::Number;
    }

    attribute def DurationUnit :> SimpleUnit;

    // (in the standard library the ISQ's base quantities, e.g. T, the duration, are its members; here only T, which
    // the AADL working group's AADL_Project uses, as isq.T)
    attribute def SystemOfQuantities {
        attribute T: Quantities::ScalarQuantityValue;
    }

    attribute isq: SystemOfQuantities;
}