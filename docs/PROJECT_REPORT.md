# Huddle: Offline Classroom Communication

Project report

## 1. Abstract

Huddle is a native Android app that lets a teacher and students communicate in a classroom with no internet connection. The teacher's phone hosts a room. Students join it with a QR code, a room code or nearby discovery. They can then receive announcements, send messages to the teacher (anonymously to classmates if they choose), and exchange files.

The app uses Google Nearby Connections in a star topology, stores everything locally with Room, and has no server. This report covers the problem, the design, the reasons behind the main technology choices, the test results so far, and what still needs to be verified on real devices.

## 2. Problem statement

Most classroom communication tools assume a working internet connection and a cloud account. In many classrooms the connection is missing, slow, or paid for by each student. Sharing a worksheet or asking a private question then falls back to paper, or does not happen.

The phones in the room already have radios that can reach each other. The problem is to use them safely and simply, without asking students to configure networks.

## 3. Objectives

1. Let a teacher open a room and students join it without internet.
2. Deliver announcements to every student and show honestly who has received them.
3. Let students write to the teacher without classmates seeing who asked.
4. Share images, PDFs and documents, with visible progress and verified results.
5. Show who is connected, without claiming that this proves attendance.
6. Keep messages after a disconnection or restart, and catch up afterwards.
7. Never show a connection or a delivery that did not happen.

## 4. Target users and requirements

**Users.** Teachers who host rooms, and students who join them. Anyone can create a room.

### Functional requirements

| ID | Requirement | Where it is met |
| --- | --- | --- |
| F1 | Create a room, and join by QR, code or nearby list | `HostSession`, `StudentSession`, `JoinScreen` |
| F2 | Teacher approves requests | `JoinPolicy`, `WaitingRoomScreen` |
| F3 | Announcements to all students | `HostSession.announce` |
| F4 | Student messages, optionally anonymous to classmates | `StudentSession.send`, `MessageBubble` |
| F5 | File sharing with progress and status | `Messenger`, `FileStore` |
| F6 | Attendance with names and connection status | `AttendanceScreen` |
| F7 | Local history and recovery | Room database, `Messenger.flush` |
| F8 | Reconnection and failure handling | `StudentSession`, `ReconnectPolicy` |

### Non-functional requirements

- Works with no internet, mobile data, cloud service or backend.
- Encrypted connections between phones.
- Accurate delivery states.
- Simple screens that need no training.
- Networking code that is independent of the interface.

## 5. Technology stack

| Area | Choice |
| --- | --- |
| Language and UI | Kotlin, Jetpack Compose, Material 3, Navigation Compose |
| Networking | Google Nearby Connections, `P2P_STAR` |
| Storage | Room for messages, DataStore for preferences, private app storage for files |
| Concurrency | Kotlin coroutines and StateFlow |
| Pattern | MVVM with a separate domain module |
| QR | ZXing for creating and decoding, CameraX for the camera |
| File picking | Android Photo Picker and Storage Access Framework |
| Build | Gradle Kotlin DSL |

ZXing decodes on the device with code that ships inside the app. Nothing has to be downloaded the first time someone scans.

## 6. System architecture

The project has two modules. `:core` is plain Kotlin and holds all the rules. `:app` holds everything that needs Android. The core defines interfaces (ports) for radios, storage and files, and the app implements them.

```mermaid
flowchart TB
    subgraph app[":app, Android"]
        UI["Compose screens"] --> VM["ViewModels"]
        VM --> SM["SessionManager"]
        SVC["Foreground service"] -.keeps process alive.-> SM
        VM --> REPO["Repositories"]
        REPO --> DB[("Room database")]
        VM --> FS["FileStore"]
        VM --> DS["SettingsStore"]
        NT["NearbyTransport"] --> GMS["Nearby Connections API"]
    end
    subgraph core[":core, plain Kotlin"]
        HS["HostSession"]
        SS["StudentSession"]
        MSG["Messenger"]
        RULES["Join policy, delivery rules, protocol"]
        PORTS["Ports: Transport, repositories, FileVault"]
        HS --> MSG
        SS --> MSG
        HS --> RULES
        SS --> RULES
        MSG --> PORTS
    end
    SM --> HS
    SM --> SS
    NT -.implements.-> PORTS
    REPO -.implements.-> PORTS
    FS -.implements.-> PORTS
```

Three decisions follow from this split.

**Networking does not depend on the interface.** `NearbyTransport` is the only class that calls Nearby Connections. No screen or view model imports it.

**The session outlives the screen.** `SessionManager` belongs to the application, so rotating the phone or changing screens does not drop the room. A foreground service tells Android that a room is live while the app is in the background.

**The rules can be tested without phones.** The real host and student engines run against each other in ordinary unit tests. Only the radio and the database are replaced, and those replacements exist only in the test source set.

Each session handles one event at a time under a lock. A disconnection and an acknowledgement arriving together cannot leave it in a half-updated state.

## 7. Wireless technologies compared

| Technology | Strengths for this project | Costs for this project |
| --- | --- | --- |
| Bluetooth | Good for discovery and small messages. Widely available | Less suitable for high-speed transfer of large files |
| Wi-Fi Direct | Higher transfer potential | The app must manage discovery, connection negotiation, network communication and device compatibility |
| Local-only hotspot | Works without internet | Needs additional networking code. Students may have to connect by hand in Wi-Fi settings |
| Google Nearby Connections | Abstracts the underlying radios. Manages much of discovery, connection setup and data transfer. Encrypted | Requires Google Play services. The app does not choose the exact radio |

### Why Nearby Connections

Google describes the API as working in a fully offline, peer-to-peer way over a combination of Bluetooth, BLE and Wi-Fi, with encrypted connections [1]. That matches the main requirement and removes the riskiest low-level work.

It does not remove the application's own work. Permissions, room management, identity, approval, message logic, storage, acknowledgements and error handling are all implemented in Huddle.

No separate Bluetooth discovery, Wi-Fi Direct or hotspot code was written.

## 8. Topology: star, cluster and bus

```mermaid
flowchart LR
    S1["Student"] <--> T(("Teacher"))
    S2["Student"] <--> T
    T <--> S3["Student"]
    T <--> S4["Student"]
```

### Star compared with cluster

Nearby offers both. In a cluster, each device can start and accept several connections. In a star, a device is either the hub or a spoke that connects to one hub. Google's guide says that cluster is more flexible but gives lower-bandwidth connections, while star is stricter and gives higher bandwidth [2].

| Question | Star | Cluster |
| --- | --- | --- |
| Matches how a class works | Yes. One teacher, many students | Partly. All devices are equal |
| Direct student links | None | Possible, so they would need to be prevented |
| Bandwidth, per Google's guide | Higher | Lower |
| Who enforces approval and removal | The hub, in one place | Must be agreed between devices |
| If the central phone leaves | Live messaging stops | Some links could remain |

Star was chosen because Huddle must not have private student chats or student-to-student links. In a star, those links do not exist, so the rule is enforced by structure and not only by code. The higher bandwidth also helps with files.

The cost is a single point of failure. Huddle accepts it, because a classroom room without its teacher has no purpose. When the hub disappears, students keep their history and see that live messaging is unavailable.

### Why not a wireless bus

In a bus topology, all devices share one communication line. Every device sees the traffic and picks out what is addressed to it.

It was not selected for these reasons:

- Nearby Connections offers cluster, star and point-to-point strategies [3]. It has no bus strategy, so a bus would have to be built and maintained separately.
- Messages from a student should reach only the teacher. A shared line works against that by design.
- Approval, removal and per-student delivery status are simpler with one separate link per student.

## 9. Main workflows

### 9.1 Creating a room and joining

```mermaid
sequenceDiagram
    actor T as Teacher
    participant H as Host phone
    participant S as Student phone
    actor P as Student
    T->>H: Create room
    H->>H: Make room id and six-character code
    H-->>S: Advertise room id, name, one-byte code hint
    P->>S: Scan QR, type code, or tap room
    S->>H: Request Nearby connection
    H-->>S: Encrypted link ready, both hold the same token
    S->>H: Join request with name and proof of code
    alt Code is wrong
        H-->>S: Rejected
    else Teacher approval needed
        H-->>S: Waiting
        T->>H: Approve
    end
    H-->>S: Accepted, with resume token and host proof
    S->>S: Check host proof, save room
    H-->>S: Announcements sent so far
```

**Discovery.** The broadcast contains the room id, room name, teacher name and a one-byte hint derived from the code. The code itself is never broadcast. The student's name is never broadcast either.

**Proof of the code.** The student does not send the code. The app computes an HMAC-SHA256 of the connection's raw authentication token, using the code as the key. The host does the same and compares. A captured proof is useless on another connection because the token is different. The host then proves itself to the student in the same way, so a phone that only copies the room name is detected.

**Joining without a code.** A student who taps a room in the nearby list has no shared secret. Teacher approval is always required, and both phones show the same four-digit number for comparison.

### 9.2 Connection states on the student's phone

```mermaid
stateDiagram-v2
    [*] --> Searching
    Searching --> Connecting: room found
    Searching --> Offline: not found in 25 s
    Connecting --> Waiting: approval needed
    Connecting --> Connected: accepted
    Waiting --> Connected: approved
    Waiting --> Rejected: declined
    Connecting --> Rejected: wrong code
    Connected --> Reconnecting: link lost
    Reconnecting --> Connected: resume token accepted
    Reconnecting --> Offline: attempts used up
    Offline --> Searching: Retry
    Connected --> Closed: room ended or expired
    Closed --> [*]
```

Reconnection waits 1, 2, 4 and then 8 seconds between attempts, and stops after six failed attempts. A returning student proves membership with a resume token, so the teacher does not have to approve them twice.

### 9.3 Messaging and delivery status

```mermaid
sequenceDiagram
    participant A as Sender app
    participant N as Nearby
    participant B as Receiver app
    A->>A: Save message, status Waiting
    A->>N: Send
    N-->>A: Transfer complete, status Sent
    N->>B: Deliver
    B->>B: Save, ignore if the id exists
    B-->>A: Acknowledge id, status Received
```

| Status | Meaning |
| --- | --- |
| Waiting | Saved on this phone only |
| Sent | Nearby reports the transfer finished. The other app has not confirmed |
| Received | The other app saved the message and replied |
| Failed | Did not get through. Tap to retry, or it is retried on reconnect |

Status only moves forward. A late "sent" event cannot replace "received". If the link drops while something is in flight, it returns to Waiting.

Every message has a random UUID, which is also the database key. A repeated message is not stored twice. It is acknowledged again, because the first acknowledgement may have been lost.

An announcement has one status per student. The teacher sees, for example, "Received by 18 of 24". Late joiners and returning students get everything they missed.

### 9.4 File transfer

1. The sender picks a file. Huddle copies it into private storage and calculates its SHA-256 checksum.
2. A message announces the file name, type, size, checksum and Nearby payload id.
3. The file follows as a separate Nearby file payload. Both phones show progress.
4. The receiver copies it into private storage and checks size and checksum.
5. Only then is the acknowledgement sent. A mismatch deletes the copy and marks the transfer as failed.

Only images, PDFs and common document types up to 50 MB are accepted. The receiver applies the same rules as the sender. It also cleans the file name and decides the file type itself, so it does not trust what the other phone claims.

### 9.5 Ending, expiry and losing the host

| Event | What students see | Can it reopen? |
| --- | --- | --- |
| Teacher ends the room | "Your teacher ended this room" | No |
| Time limit reached | "This room's time is up" | No |
| Host out of range, closed or crashed | "Reconnecting", then "You're offline" with Retry | Yes, until the time limit |
| Student removed | "You were removed from this room" | Only if the teacher allows it |

Saved messages stay readable in every case. The time limit is sent as time remaining, not as a clock time, because phone clocks disagree.

## 10. Identity and anonymity

Each installation creates a random id. It is not linked to a hardware identifier, phone number or account. A student chooses a display name for the room. If two students use the same name, the second becomes "Ali (2)".

| Who | What they learn about an anonymous message |
| --- | --- |
| Classmates | Nothing. The message is never sent to them |
| Teacher | The message, marked anonymous. The name appears after a tap |
| Anyone nearby | Student names are not broadcast. Content is encrypted by Nearby |

**Anonymity to classmates is structural.** Student messages go only to the host, and the host never forwards them. There is no hidden sender field on other phones that could leak.

**The teacher can always identify the sender.** This supports student safety and discourages abuse. The app says so on the same control that turns anonymity on. The name stays hidden until tapped because a teacher's screen may be on a projector.

**Limits.** Display names are not verified against a school register. The teacher confirms who is joining. Anonymity also does not protect against someone looking at the student's screen.

## 11. Database design

```mermaid
erDiagram
    ROOMS ||--o{ MEMBERS : has
    ROOMS ||--o{ MESSAGES : contains
    MESSAGES ||--o{ DELIVERIES : tracks
    ROOMS {
        string id PK
        string name
        string hostName
        string role
        string code
        string selfName
        string resumeToken
        long createdAt
        long expiresAt
        long endedAt
    }
    MEMBERS {
        string roomId PK
        string deviceId PK
        string name
        string state
        string resumeToken
        long firstJoinedAt
        long lastSeenAt
        string presence
    }
    MESSAGES {
        string id PK
        string roomId FK
        string kind
        boolean outgoing
        string senderId
        string senderName
        boolean anonymous
        string text
        long sentAt
        long storedAt
        string file_name
        string file_sha256
        string file_path
    }
    DELIVERIES {
        string messageId PK
        string recipientId PK
        string status
    }
```

`MESSAGES` also stores the file type and size.

- `MEMBERS` exists only on the teacher's phone.
- `DELIVERIES` has one row per recipient. A student has one row per message, for the teacher.
- `sentAt` is the sender's clock and is displayed. `storedAt` is the local clock and is used for ordering.
- Attendance is two separate facts. `lastSeenAt` comes from the connection. `presence` is set only by the teacher.
- Deleting a room deletes its members, messages, deliveries and files.

## 12. Permissions

| Permission | Versions | Requested at runtime |
| --- | --- | --- |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` | Up to API 30 | No |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | All | No |
| `ACCESS_COARSE_LOCATION` | Up to API 32 | Yes |
| `ACCESS_FINE_LOCATION` | API 29 to 32 | Yes |
| `BLUETOOTH_ADVERTISE`, `CONNECT`, `SCAN` | API 31 and later | Yes |
| `NEARBY_WIFI_DEVICES` | API 33 and later | Yes |
| `CAMERA` | All | Yes, only for scanning |
| `POST_NOTIFICATIONS` | API 33 and later | Yes, optional |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | By version | No |

Before hosting or joining, a checklist shows which switches are missing. Each one is turned on through Android's own dialog. If the switch is still off afterwards, the exact settings page opens. The app watches the switches and reconnects by itself when they come back on.

The Nearby ranges follow Google's setup guide [4]. The scan and Wi-Fi permissions are flagged as never used for location. Storage permission is not needed, because files are picked through system pickers.

If a permission is refused, the app explains why it is needed and offers to try again or open settings. If the camera is refused, code entry and nearby discovery still work.

The app removes the `INTERNET` permission from its own manifest. Google also states that the Nearby SDK in Google Play services collects usage analytics, which users control in their Google settings [1]. That happens in Google Play services, not in Huddle.

## 13. Security summary

| Risk | Response |
| --- | --- |
| Someone listens to the radio | Nearby encrypts the connection |
| A stranger joins | Code proof, teacher approval, removal |
| A fake room copies the name | Host must prove it knows the code. Applies to QR, code and reconnection |
| A student imitates another device id | A resume token is required, otherwise the teacher is asked |
| Malformed or oversized data | Lengths are checked before memory is used. Bad frames are dropped |
| A harmful file name or type | Name is cleaned, type is checked against a fixed list |
| A corrupted file | Size and SHA-256 must match |

**Remaining risks.** A six-character code has limited strength. An attacker who gets a student to connect to a fake room could try to work out the code offline from the proof. Teacher approval, which is on by default, limits the effect. Tap-to-join relies on people comparing the four digits.

## 14. Testing and results

### 14.1 Automated tests: run and passing

34 tests in `:core` pass. The suite was repeated several times to look for timing problems and gave the same result.

| Group | Tests | What is covered |
| --- | --- | --- |
| Protocol | 10 | Round trips, Urdu and emoji text, 20,000 damaged inputs, broadcast size, QR parsing, proofs |
| Rules | 6 | Join decisions, delivery states, names, file rules, reconnect timing |
| Sessions | 18 | Real host and student engines working together |

The session tests cover:

- Joining by code, by approval, being declined and asking again
- Wrong code, and a fake host that is detected
- Announcements reaching everyone, and student messages never reaching classmates
- Reconnecting with messages queued on both sides and no duplicates
- A lost acknowledgement staying at Sent, then resolving
- Files in both directions, a corrupted file, and a successful retry
- Ending, expiry, a vanished host, removal and return
- Radio and permission problems being reported

The radio and database are replaced in these tests. **They show that the logic is correct. They do not show anything about real radio behaviour.**

### 14.2 App module

Version 1.0 was built and used on phones by the developer, who confirmed messaging and file sharing. Version 1.1 changed the setup flow and interface. It has been type-checked as described below and still needs its own build and device run.

The development environment could not reach Google's Maven repository, so the Android SDK, Compose compiler and Room compiler were not available. The following was done instead:

- The whole app module was compiled with the Kotlin 2.0.21 compiler against hand-written stubs of the Android, Compose, Room, CameraX and Nearby APIs. It reported no errors.
- Library imports and stub signatures were compared with the API listings that AndroidX publishes for the same release lines. Room, the icon set and a few helper functions have no such listing and were checked by hand.
- Resource files and the manifest were checked as valid XML.
- Every database query was run against SQLite with tables that match the entities.

This catches mistakes in the project's own code. It does not replace a real build, and it does not check Room's generated code or Compose compiler rules. The included GitHub workflow performs the real build.

### 14.3 Device tests: to be completed

These need at least two phones, with airplane mode on and Bluetooth and Wi-Fi switched back on. No results are claimed here.

| # | Test | Expected | Result |
| --- | --- | --- | --- |
| 1 | Join by QR | Request appears on the host with "Has the room code" | Not run |
| 2 | Join by typed code | Same as above | Not run |
| 3 | Join from the nearby list | Same four digits on both phones | Not run |
| 4 | Announcement to all students | Count reaches the number of students | Not run |
| 5 | Anonymous message | Name hidden until tapped. Nothing on other students' phones | Not run |
| 6 | Send a photo, a PDF and a file of about 40 MB | Progress moves, file opens | Not run |
| 7 | Leave range and return | Reconnects, missed messages arrive once | Not run |
| 8 | Turn Bluetooth off on the host | Students go to Reconnecting, then Offline | Not run |
| 9 | Lock the host's screen for 10 minutes | Room stays live | Not run |
| 10 | Force-stop and reopen both apps | History is there, room can be resumed | Not run |
| 11 | Refuse each permission | Clear message and a way forward | Not run |
| 12 | Add students until joining becomes unreliable | Record the number and the phone models | Not run |
| 13 | Android 9, 11, 12, 13 and 15 | Tests 1 to 8 pass | Not run |

## 15. Limitations

1. **No measured device results.** Joining, messaging and file sharing have been used successfully on phones. Range, speed, battery use and room size have not been measured.
2. **Room size depends on the host phone.** Google's strategy guide gives no device limit [2], so this report does not state one.
3. **Google Play services is required.**
4. **The host is a single point of failure.** Another phone cannot take over the room.
5. **Files restart from zero** after an interruption, and an announcement file is sent separately to each student.
6. **Connection is not attendance.** A phone can be connected from the corridor, or left in a bag.
7. **Local data is not separately encrypted.** It relies on Android's app storage protection. Backup is turned off.
8. **Battery savers** on some phones may stop the app despite the foreground service.
9. **English only.**

## 16. Future improvements

### iOS

An iOS version needs its own assessment and its own implementation. It should not be assumed to behave like the Android app.

Google says Nearby Connections is available for Android and iOS and supports communication between them [5]. However, the readme of Google's open-source Nearby project lists Wi-Fi LAN as the only supported medium for its Swift library [6]. That would mean both phones need to be on the same Wi-Fi network, which an offline classroom may not have. The readme may change, so this has to be checked again at the time.

The assessment should answer:

1. Which mediums does the current iOS library support, and can they work with no access point?
2. Can an iPhone host, or only join?
3. What happens to the connection when the iOS app goes to the background?
4. Is the raw authentication token available and identical on both platforms? The join proof depends on it.

The interface would be written separately, for example in SwiftUI. The message format is documented in `Frames.kt` and does not depend on Android, so both apps could share it.

### Other ideas

- Urdu and other languages, with right-to-left layouts checked
- Attendance export to CSV
- Private teacher replies to one student
- Polls and quick quizzes
- Resuming interrupted files
- Encrypting the local database

## 17. Conclusion

Huddle shows how a classroom tool can work without internet by using the phones already in the room. Nearby Connections handles the radios, and a star topology matches how a class works while preventing student-to-student links by structure.

The logic that decides who joins, what was delivered and what to do after a failure is separate from Android and covered by passing tests. The app avoids overstating what it knows: sent is not received, and connected is not present.

The next step is practical. Build the app with the Android SDK, complete the device tests in section 14.3, and record the measured results here.

## References

1. Google, Nearby Connections overview. <https://developers.google.com/nearby/connections>
2. Google, Nearby Connections strategies. <https://developers.google.com/nearby/connections/strategies>
3. Google, `Strategy` API reference. <https://developers.google.com/android/reference/com/google/android/gms/nearby/connection/Strategy>
4. Google, Nearby Connections for Android, get started. <https://developers.google.com/nearby/connections/android/get-started>
5. Google, Nearby. <https://developers.google.com/nearby>
6. Google, Nearby project on GitHub. <https://github.com/google/nearby>
