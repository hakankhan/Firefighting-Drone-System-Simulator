# Firefighting Drone System – Iteration 4
SYSC-3303:G1

---

## Students

- Aarjav Mitkari – 101268372  
  Worked on: Scheduler state machine, scheduling logic, unit tests (FSM), Class diagram, State machine diagram

- Fareed El Bokl – 101256495  
  Worked on: Fix bugs concerning drone travel speed, and drones not returning to base after program completion, updated/added tests, added initial Fault infrastructure
  (updating input file and its parsing, adding enum), and updated gui to live reflect packet loss and corrupted message faults

- Hakan Khan – 101237616  
  Worked on: GUI components, GUI updates for drone state + active incidents, Sequence Diagrams, faults: nozzle jammed, drone stuck

- Random Hygaard – 101273397  
  Worked on:

---

## Overview

Iteration 4 builds on the distributed UDP architecture introduced in Iteration 3 and expands the system into a timed fault-tolerant simulation of coordinated firefighting drones.

- Scheduler Subsystem
- Drone Subsystem
- Fire Incident Subsystem

The system now supports:

- Communication between subsystems using UDP messages and wire-safe `Message` payloads
- Running the Scheduler, Drone, and Fire Incident subsystems as separate processes
- Timed playback of `FIRE_DETECTED` and `DRONE_REQUEST` events from CSV input
- Operational fault injection and recovery for `DRONE_STUCK_MID_FLIGHT`, `NOZZLE_JAMMED`, `PACKET_LOSS`, and `CORRUPTED_MESSAGE`
- Reliable assignment flow using `ASSIGN`, `ASSIGN_ACK`, retry-on-timeout handling, and reassignment when a drone becomes unavailable
- Live GUI updates for drones, active fires, simulation time, and visible fault indicators
- Simulation speed control, automatic drone recall to base, and graceful shutdown when the run is complete
- Multi-drone dispatching, rerouting, and workload balancing using completed workload counts and zone distance

The Scheduler remains the central coordinator for fire assignment, drone telemetry, fault handling, simulation timing, and multi-drone workload balancing.

---

## Iteration 4 Features

### Distributed UDP Subsystems
- `SchedulerSubsystem.main()` runs the Scheduler process
- `DroneSubsystem.main()` runs a Drone process
- `FireIncidentSubsystem.main()` runs the Fire Incident process
- All subsystem communication now uses `UdpTransport`, `TransportAddress`, and wire-safe `Message` payloads
- Iteration 4 adds message-driven control and reliability handling using `ASSIGN_ACK`, `FAULT_INJECT`, `RETURN_TO_BASE`, `RELEASE_ASSIGNMENT`, `SHUTDOWN`, and `SPEED_CHANGE`

### Scheduler Subsystem
The Scheduler now:
- Registers drones dynamically from `DRONE_STATUS` messages
- Tracks each drone's UDP address, assignment, current zone, target zone, remaining incident work, and completed workload
- Chooses the best idle drone using:
  - lowest completed incident count first
  - shortest zone distance as a tie-breaker
  - drone ID as a final deterministic tie-breaker
- Queues fire events when no suitable idle drone is available
- Supports same-severity rerouting when an en-route drone will pass through a newly requested zone
- Requires `ASSIGN_ACK` for assignments, retries once on timeout, then marks the drone unreachable and reassigns the event
- Injects operational faults from timed `DRONE_REQUEST` events
- Immediately reassigns fires when a drone becomes stuck mid-flight
- Reassigns or hands off work when a nozzle jam or return-to-base repair path makes another idle drone a better choice
- Forwards `COMPLETE` messages back to the Fire Incident Subsystem
- Recalls drones to base and issues `SHUTDOWN` after all fire incidents are complete and all reachable drones are back at base
- Tracks active incidents using `getActiveIncidentCount()`

### Drone Subsystem (State Pattern)

Drone states implemented:

- IDLE
- WAITING_RETRY
- EN_ROUTE
- DROPPING_AGENT
- RETURNING_TO_BASE
- REFILLING
- STUCK
- NOZZLE_JAMMED

Each drone now:
- Runs independently as its own process
- Binds to its own UDP socket and auto-generates a unique drone ID from its local port
- Acknowledges assignments with `ASSIGN_ACK`
- Can enter `WAITING_RETRY` when simulating packet loss on the first assignment acknowledgement
- Accepts scheduler control messages including `ASSIGN`, `REROUTE`, `FAULT_INJECT`, `RETURN_TO_BASE`, `RELEASE_ASSIGNMENT`, `SHUTDOWN`, and `SPEED_CHANGE`
- Sends `DRONE_STATUS` when starting, changing state, and moving between zones
- Reports telemetry including state, position, target zone, current assignment, remaining required litres, and completed count
- Sends `DRONE_ARRIVED` upon reaching the assigned zone
- Sends `COMPLETE` when the incident is resolved
- Pauses or degrades travel under `CORRUPTED_MESSAGE` and `PACKET_LOSS`
- Returns to base for refill or repair and may resume or release work depending on Scheduler decisions
- Shuts down gracefully when instructed by the Scheduler or when a stuck-mid-flight failure makes it unavailable

### Fire Incident Subsystem

The Fire Incident Subsystem now:
- Reads timed events from CSV, including the optional `Fault` column
- Sends both fire incidents and drone-fault trigger events to the Scheduler over UDP as `FIRE_EVENT` messages
- Waits for `COMPLETE` confirmations only for real fire incidents (`FIRE_DETECTED`)
- Ignores non-fire completions for shutdown accounting
- Runs independently of the Scheduler and Drone processes

### Fault Injection and Recovery

Supported Iteration 4 fault types:
- `DRONE_STUCK_MID_FLIGHT`
- `NOZZLE_JAMMED`
- `PACKET_LOSS`
- `CORRUPTED_MESSAGE`

Recovery behaviour:
- A stuck drone becomes unavailable and its assigned fire is re-queued for reassignment
- A nozzle jam sends the drone back through a repair/refill path and may trigger reassignment or handoff to another idle base drone
- Packet loss can drop the first `ASSIGN_ACK`, trigger scheduler retry logic, and temporarily degrade travel speed
- A corrupted message can produce a temporary movement pause or an invalid assignment payload that must be retried

### GUI and Simulation

Iteration 4 also adds:
- A scheduler-owned GUI that renders the current simulation
- A simulation clock driven by scheduled event times
- Active fire count and an event log panel
- Live zone, fire, and drone rendering
- Fault visualization for packet loss and corrupted messages
- A speed slider that broadcasts `SPEED_CHANGE` to active drones
- A scale slider for map rendering

---

## Requirements

- Java JDK 17 (or compatible)
- IntelliJ IDEA (recommended)
- No external libraries required

---

## Build and Run Instructions
Precondition:
in IntelliJ open Run ->  Edit Configurations
Select DroneSubsystem run configuration
click 'Modify Options' dropdown
Ensure 'Allow multiple instances' is selected
save/apply
    or else you will only be able to run a single drone

1. Open project in IntelliJ
2. Mark src/ as Sources Root
3. Ensure data/ contains:
   - Zone CSV
   - Event CSV
4. Run:
   - SchedulerSubsystem.main()
   - DroneSubsystem.main() as many times as you want drones
   - FireIncidentSubsyste.main()
5. Observe:
   - Fire events read
   - Assignments sent
   - Drone state transitions
   - Completion messages
   - GUI updates

---

## Project Structure

project-root/
|- src/
|  |- App.java
|  |- io/
|  |  |- IncidentCsvReader.java
|  |  |- ZoneCsvReader.java
|  |- model/
|  |  |- DroneOperationState.java
|  |  |- DroneStatusReport.java
|  |  |- FireEvent.java
|  |  |- Message.java
|  |  |- EventType.java
|  |  |- FaultType.java
|  |  |- MessageType.java
|  |  |- Severity.java
|  |  |- Zone.java
|  |- transport/
|  |  |- MessageCodec.java
|  |  |- ReceivedMessage.java
|  |  |- Transport.java
|  |  |- TransportAddress.java
|  |  |- UdpConfig.java
|  |  |- UdpTransport.java
|  |- gui/
|  |  |- Clock.java
|  |  |- GUI.java
|  |  |- RenderPanel.java
|  |- subsystems/
|     |- SchedulerSubsystem.java
|     |- FireIncidentSubsystem.java
|     |- DroneSubsystem.java
|
|- data/
|  |- Sample_event_file.csv
|  |- Sample_zone_file.csv
|
|- test/
|  |- io/
|  |  |- IncidentCsvReaderTest.java
|  |- subsystems/
|     |- DroneSubsystemTest.java
|     |- FireIncidentSubsystemTest.java
|     |- SchedulerSubsystemTest.java
|  |- transport/
|     |- MessageCodecTest.java
|     |- UdpTransportTest.java
|
|- README.txt

---

## Testing

All classes are tested using JUnit 5.

Test Classes:
- IncidentCsvReaderTest
- DroneSubsystemTest
- FireIncidentSubsystemTest
- SchedulerSubsystemFsmTest
- MessageCodecTest
- UdpTransportTest

---

## Running Tests

1. Mark test/ as Test Sources Root (if needed)
2. Ensure JUnit 5 is configured
3. Right-click test folder → Run

Terminal output will display test pass/fail results for each class.

---

## Notes

1. In-memory transport simulates message passing.
2. State Pattern is used for both Scheduler and Drone.
3. Scheduling logic is structured for extension to multiple drones.
4. GUI reflects real-time drone state and active incident count.
5. The system is designed to scale in Iteration 3 to support multiple drones and throughput optimization.
