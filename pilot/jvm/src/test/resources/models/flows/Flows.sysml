// Messages with and without ends (FlowUsageAdapter.makeMessageAbstract), and flows between ports.
package Flows {
	item def Msg;
	port def P {
		out item m : Msg;
	}

	part def Sender {
		port p : P;
	}
	part def Receiver {
		port p : ~P;
	}

	part system {
		part sender : Sender;
		part receiver : Receiver;
		message m1 of Msg from sender to receiver;
		message m2 of Msg;
		message m3;
		flow of Msg from sender.p.m to receiver.p.m;
	}
}
