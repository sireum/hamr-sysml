// Multiplicity bounds that refer to features (their featuring types come from the multiplicity range), and a
// feature with a featuring type of its own.
package Features {
	private import ScalarValues::*;

	classifier Box {
		feature n : Natural;
		feature items[0..n];
		feature pairs[n];
	}

	classifier Outer;
	classifier Inner {
		feature count : Natural;
		feature listed[count] featured by Outer;
	}

	feature top[1..2] : Box;
}
