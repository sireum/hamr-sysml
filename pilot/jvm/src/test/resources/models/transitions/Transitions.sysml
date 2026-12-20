// Transitions whose payload parameters are named by their triggers' payload parameters
// (ReferenceUsage_namingFeature), with and without a short name, and a transition with no trigger. The pilot does not
// resolve byBoth (a payload with both a short name and a name is found by its name only).
package Transitions {
	item def Signal;

	state def S {
		entry; then off;
		state off;
		state on;
		state idle;
		transition turnOn first off accept <s> : Signal then on;
		transition turnOff first on accept <t> stop : Signal then off;
		transition rest first on accept sig : Signal then idle;
		transition wake first idle then off;
	}

	alias byShortName for S::turnOn::s;
	alias byBoth for S::turnOff::t;
	alias byName for S::turnOff::stop;
	alias plain for S::rest::sig;
}
