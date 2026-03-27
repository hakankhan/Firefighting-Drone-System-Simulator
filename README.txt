# Firefighting Drone System – Iteration 2  
SYSC-3303:G1

---

## Students

- Aarjav Mitkari – 101268372  
  Worked on: Scheduler state machine, scheduling logic, unit tests (FSM), Class diagram, State machine diagram

- Fareed El Bokl – 101256495  
  Worked on: Updating three subsystems to run as separate processes, added multi-drone functionality, added/updated subsystem tests

- Hakan Khan – 101237616  
  Worked on: GUI components, GUI updates for drone state + active incidents, Sequence Diagrams, faults: nozzle jammed, drone stuck

- Random Hygaard – 101273397  
  Worked on:

---

## Overview

Iteration 3 extends the system by distributing the three subsystems into separate UDP-based programs:

- Scheduler Subsystem
- Drone Subsystem
- Fire Incident Subsystem

The system now supports:

- Communication between subsystems using UDP messages only
- Running the Scheduler, Drone, and Fire Incident subsystems as separate processes
- Multiple independent drone processes registering with the Scheduler at runtime
- Scheduler-controlled dispatching and rerouting of drones
- Drone state transitions (Idle → En Route → Dropping → Returning → Refilling)
- Drone status reporting to the Scheduler while traveling and servicing incidents
- Balanced scheduling decisions using completed workload counts and zone distance

The Scheduler is now the central coordinator for fire assignments, drone status tracking, and multi-drone workload balancing.

---

## Iteration 3 Features

### Distributed UDP Subsystems
- `SchedulerSubsystem.main()` runs the Scheduler process
- `DroneSubsystem.main()` runs a Drone process
- `FireIncidentSubsystem.main()` runs the Fire Incident process
- All subsystem communication now uses `UdpTransport`, `TransportAddress`, and wire-safe `Message` payloads

### Scheduler Subsystem
The Scheduler now:
- Registers drones dynamically from `DRONE_STATUS` messages
- Tracks each drone's UDP address, current zone, target zone, assignment, and completed workload
- Chooses the best idle drone using:
  - lowest completed incident count first
  - shortest zone distance as a tie-breaker
  - drone ID as a final deterministic tie-breaker
- Queues fire events when no suitable idle drone is available
- Supports same-severity rerouting when an en-route drone will pass through a newly requested zone
- Forwards `COMPLETE` messages back to the Fire Incident Subsystem
- Tracks active incidents using:
  getActiveIncidentCount()

### Drone Subsystem (State Pattern)

Drone states implemented:

- IDLE
- EN_ROUTE
- DROPPING_AGENT
- RETURNING_TO_BASE
- REFILLING

Each drone now:
- Runs independently as its own process
- Binds to its own UDP socket and auto-generates a unique drone ID from its local port
- Waits for `ASSIGNMENT` and `REROUTE` messages from the Scheduler
- Sends `DRONE_STATUS` when starting, changing state, and moving between zones
- Sends `DRONE_ARRIVED` upon reaching the assigned zone
- Sends `COMPLETE` when the incident is resolved

### Fire Incident Subsystem

The Fire Incident Subsystem now:
- Reads incidents from CSV
- Sends each incident to the Scheduler over UDP as a `FIRE_EVENT`
- Waits for `COMPLETE` confirmations from the Scheduler
- Runs independently of the Scheduler and Drone processes

### Scheduling Logic (Iteration 3)

Current decision rules:
- If an idle drone is available, dispatch the best candidate based on fairness and distance
- If no idle drone is available, queue the event
- If an en-route drone with the same severity will pass through the new event's zone, reroute that drone first

This satisfies:
“The Scheduler coordinates multiple drones, ensuring balanced workloads.”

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
|  |  |- FireEvent.java
|  |  |- Message.java
|  |  |- EventType.java
|  |  |- MessageType.java
|  |  |- Severity.java
|  |  |- Zone.java
|  |- transport/
|  |  |- Transport.java
|  |  |- InMemoryTransport.java
|  |  |- Endpoint.java
|  |- subsystems/
|     |- SchedulerSubsystem.java
|     |- FireIncidentSubsystem.java
|     |- DroneSubsystem.java
|  |- gui/
|     |- GUI.java
|
|- data/
|  |- Sampleeventfile.csv
|  |- Zones.csv
|
|- test/
|  |- io/
|  |  |- IncidentCsvReaderTest.java
|  |- model/
|  |  |- FireEventTest.java
|  |  |- ZoneTest.java
|  |  |- MessageTest.java
|  |- transport/
|  |  |- InMemoryTransportTest.java
|  |- subsystems/
|     |- DroneSubsystemTest.java
|     |- FireIncidentSubsystemTest.java
|     |- SchedulerSubsystemFsmTest.java
|
|- README.md

---

## Testing

All classes are tested using JUnit 5.

Test Classes:
- IncidentCsvReaderTest
- DroneSubsystemTest
- FireIncidentSubsystemTest
- SchedulerSubsystemFsmTest
- InMemoryTransportTest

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
