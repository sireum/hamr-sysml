standard library package MeasurementReferences {
    attribute def UnitPrefix;

	attribute def ConversionByPrefix {
		attribute prefix: UnitPrefix;
		attribute referenceUnit: UnitPrefix;
	}

	attribute def TensorMeasurementReference {}

	// (in the standard library a measurement unit, whose quantity dimension is computed from its unit power
	// factors; here what the AADL working group's AADL_Project uses: a measurement reference with a quantity
	// dimension)
	attribute def DerivedUnit :> TensorMeasurementReference {
		attribute quantityDimension: Quantities::QuantityDimension;
	}
 }