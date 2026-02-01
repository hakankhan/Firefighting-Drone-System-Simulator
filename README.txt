Firefighting Drone System - Iteration 1
SYSC-3303:G1

---
Students
- Aarjav Mitkari - 101268372
  - Worked on: csv parser for events, model package, transport package, SchedulerSubsystem, UML Class Diagram
- Fareed El Bokl - 101256495
  - Worked on: DroneSubsystem, FireIncidentSubsystem, App (main class), IncidentCsvReaderTest, DroneSubsystemTest, FireIncidentSubsystemTest, SchedulerSubsystemTest
- Hakan Khan - 101237616
  - Worked on: all GUI components, and hooks to other components, csv parser for zones, Sequence Diagram
- Random Hygaard - 101273397

---
Overview
This iteration establishes basic communication between the three main subsystems of the firefighting drone system:
- Fire Incident Subsystem 
- Scheduler Subsystem 
- Drone Subsystem 

The goal of Iteration 1 is to demonstrate that the system can:
- Read fire/drone events from a CSV file
- Pass events from the Fire Incident Subsystem to the Scheduler
- Allow the Drone Subsystem to consult (poll) the Scheduler for work
- Send completion acknowledgments back through the Scheduler

At this stage, the Scheduler primarily acts as a pass-through communication channel. No real scheduling optimization or UDP networking is implemented yet.

---
Requirements
- Java JDK 17 (or compatible)
- IntelliJ IDEA (recommended)
- No external libraries required
- No UDP communication (in-memory transport used)

---
Build and Run Instructions
1. Open the project in IntelliJ IDEA
2. Ensure the src/ directory is marked as Sources Root
3. Ensure the data/ directory contains the CSV input file
4. Run the application by executing:
- App.java
5. Observe console output showing:
- Events read from the CSV
- Assignments sent to the Drone
- Completion confirmations forwarded to Fire Incident

---
Project Structure
project-root/
|- src/
|  |- App.java
|  |- io/
|  |  |- IncidentCsvReader.java
|  |- model/
|  |  |- FireEvent.java
|  |  |- Message.java
|  |  |- EventType.java
|  |  |- MessageType.java
|  |  |- Severity.java
|  |- transport/
|  |  |- Transport.java
|  |  |- InMemoryTransport.java
|  |  |- Endpoint.java
|  |- subsystems/
|     |- SchedulerSubsystem.java
|     |- FireIncidentSubsystem.java
|     |- DroneSubsystem.java
|─ data/
|  |- Sampleeventfile.csv
|- test/
|  |- io/
|  |  |- IncidentCsvReaderTest.java
|  |- subsystems/
|  |  |- DroneSubsystemTest.java
|  |  |- FireIncidentSubsystemTest.java
|  |  |- SchedulerSubsystemTest.java
|- README.md

---
Sample Data

The input csv file is located in: 
- data/

Example Format:

Time,ZoneID,EventType,Severity

14:03:15,3,FIREDETECTED,High

14:10:00,7,DRONEREQUEST,Moderate

Only the event table is parsed in Iteration 1. Zone geometry is deferred to later iterations.

---
Running Tests

JUnit 5 tests are placed in a separate test/ directory.

To run tests in IntelliJ:
- Mark the 'test' directory as 'test sources root' (If needed). Do this by right-clicking it, then clicking 'Mark Directory As'.
- If needed, add Junit to the classpath
- Right-click the test directory or an individual test class
- Select Run

Test Classes:
- IncidentCsvReaderTest
- DroneSubsystemTest
- FireIncidentSubsystemTest
- SchedulerSubsystemTest

---
Notes

1. Polling is used by the Drone Subsystem to consult the Scheduler due to the absence of UDP communication in this iteration.
2. The Scheduler stores incoming events in an internal queue to preserve arrival order.
3. The design supports future extensions such as multiple drones, UDP-based communication, and real scheduling logic.
