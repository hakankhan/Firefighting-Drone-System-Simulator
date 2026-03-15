# Firefighting Drone System – Iteration 2  
SYSC-3303:G1

---

## Students

- Aarjav Mitkari – 101268372  
  Worked on: Scheduler state machine, scheduling logic, unit tests (FSM), Class diagram, State machine diagram

- Fareed El Bokl – 101256495  
  Worked on: Drone state machine, FireIncidentSubsystem, App (main class), subsystem tests  

- Hakan Khan – 101237616  
  Worked on: GUI components, GUI updates for drone state + active incidents, Sequence Diagrams  

- Random Hygaard – 101273397  
  Worked on:

---

## Overview

Iteration 2 extends the system by introducing finite state machines (FSMs) for both:

- Scheduler Subsystem  
- Drone Subsystem  

The system now supports:

- Explicit scheduling decisions (even with one drone)
- Drone state transitions (Idle → En Route → Dropping → Returning → Refilling)
- Scheduler state transitions (Waiting ↔ Dispatched)
- GUI updates for:
  - Drone state
  - Number of active incidents

This iteration assumes a single drone but structures scheduling logic to support multiple drones in Iteration 3.

---

## Iteration 2 Features

### Scheduler Subsystem (State Pattern)
- WAITING state
- DISPATCHED state
- Explicit scheduling decision via:

  chooseDroneFor(FireEvent e)

Even though only one drone exists, this method formalizes scheduling logic and prepares for multi-drone support.

### Drone Subsystem (State Pattern)

Drone states implemented:

- IDLE
- EN_ROUTE
- DROPPING_AGENT
- RETURNING_TO_BASE
- REFILLING

The drone:
- Polls the scheduler when idle
- Sends DRONE_ARRIVED upon reaching zone
- Sends COMPLETE when incident is resolved

### Scheduling Logic (Iteration 2)

The Scheduler:
- Queues incoming fire events (FIFO)
- Dispatches only if drone is available
- Tracks active incidents using:

  getActiveIncidentCount()

Current decision rule:
- If droneAvailable == true → dispatch
- Else → queue

This satisfies:
“Implement core scheduling logic to decide which drone handles a new fire.”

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