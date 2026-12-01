# Tomasulo Algorithm GUI Simulator (CSEN 702)

A cycle-by-cycle **Tomasulo Dynamic Scheduling** and **Regular In-Order Pipeline** GUI simulator built with **Java** and **JavaFX** for **CSEN 702: Microprocessors (GUC, Winter 2026)**.

## Prerequisites & Setup Guide (Eclipse)

Follow these steps to clone the repository and configure JavaFX on your machine without breaking the shared project build path.

### 1. Clone the Repository

Open a terminal (or Git Bash) and clone the repo:

```
git clone https://github.com/elgebaly671/MIcro-project.git
cd MIcro-project

```

### 2. Import the Project into Eclipse

1. Open **Eclipse IDE**.

2. Go to **`File -> Open Projects from File System...`** (or **`File -> Import -> General -> Existing Projects into Workspace`**).

3. Click **Directory...**, select the cloned `MIcro-project` folder, and click **Finish**.

### 3. Check & Configure the Right JDK

This project uses modern Java features (such as `record`), so you need **JDK 17 (LTS)** or **JDK 21 (LTS)**.

1. In Eclipse, go to **`Window -> Preferences -> Java -> Installed JREs`** *(macOS: `Eclipse -> Settings -> Java -> Installed JREs`)*.

2. Make sure a **JDK 17** or **JDK 21** installation is checked (do **not** use JDK 1.8 / JRE 8).

3. Click **Apply and Close**.

4. Right-click the project in Package Explorer -> **`Properties -> Java Compiler`**, and confirm the **Compiler compliance level** is set to **17** (or **21**).

### 4. Download the Matching JavaFX SDK

1. Go to the [Gluon JavaFX Download Page](https://gluonhq.com/products/javafx/).

2. Download the **SDK** (not `jmods`) matching your OS and architecture:

   * **JavaFX 21 LTS** if you are using **JDK 17 – 22** *(Recommended for this team)*.

   * **JavaFX 25 LTS** if you are using **JDK 23+**.

3. Extract the downloaded ZIP to a permanent location on your machine (for example, `C:\javafx-sdk-21` on Windows or `/Users/<you>/javafx-sdk-21` on macOS).

4. Verify that the extracted folder contains a `lib/` subfolder with `.jar` files (`javafx.controls.jar`, `javafx.fxml.jar`, etc.).

### 5. Create the `JavaFX` User Library in Eclipse

> **Important Team Rule:** Name your User Library **exactly** `JavaFX` so Eclipse resolves everyone's local SDK path automatically when pulling from Git.

1. Go to **`Window -> Preferences -> Java -> Build Path -> User Libraries`**.

2. Click **New...**, type **`JavaFX`**, and click **OK**.

3. Select `JavaFX`, click **Add External JARs...**, open your `javafx-sdk/lib` folder, select **all** `.jar` files (`Ctrl+A`), and click **Open**.

4. Click **Apply and Close**.

5. If Eclipse shows red errors on `javafx.*` imports, right-click the project -> **`Build Path -> Configure Build Path -> Libraries`**, select **Classpath**, click **`Add Library... -> User Library -> Next`**, check **`JavaFX`**, and click **Finish -> Apply and Close**.

### 6. Configure VM Arguments & Run

1. In Package Explorer, right-click **`src/application/TomasuloApp.java`** -> **`Run As -> Java Application`**.
   *(The first run will fail with `"JavaFX runtime components are missing"`—this is expected and creates the Run Configuration.)*

2. Go to **`Run -> Run Configurations...`** -> select **`TomasuloApp`** under **Java Application** -> open the **`Arguments`** tab.

3. In the **VM arguments** box (the lower box), paste the command for your OS using your exact `lib` path:

   * **Windows:**

     ```
     --module-path "C:\javafx-sdk-21\lib" --add-modules javafx.controls,javafx.fxml
     
     ```

   * **macOS / Linux:**

     ```
     --module-path /path/to/javafx-sdk-21/lib --add-modules javafx.controls,javafx.fxml
     
     ```

4. Click **Apply**, then **Run**.

5. Once the window opens, click **`Load .txt`** and load `test_program.txt` to test the parser, FIFO queue, structural stalls, Step Back, and Reset.

## Files Created So Far

All source files currently live under `src/application/`.

### Core Models & Shared Contracts

* **`Opcode.java`** — Enum of all supported MIPS64 instructions (`ADD.D`, `SUB.D`, `MUL.D`, `DIV.D`, `ADDI`, `SUBI`, `LW`, `LD`, `L.S`, `L.D`, `SW`, `SD`, `S.S`, `S.D`, `BNE`, `BEQ`), mapping each opcode to its required `StationType`.

* **`StationType.java`** — Enum defining the hardware execution unit categories (`FP_ADD`, `FP_MUL`, `INT_ALU`, `LOAD`, `STORE`, `BRANCH`).

* **`Instruction.java`** — Data model representing a single parsed MIPS64 instruction (unique ID, PC index, raw text, opcode, destination/source registers, immediate/offset, branch target label/PC, and lifecycle timing fields).

* **`ParsedProgram.java`** — Container holding the ordered list of parsed `Instruction` objects and the resolved `label -> PC index` map produced by the parser.

* **`ParseException.java`** — Custom exception thrown when an assembly `.txt` file contains syntax errors, invalid register names, unknown opcodes, or unresolved branch labels (includes the exact line number).

* **`ExecutionUnitDispatcher.java`** — Shared interface connecting the Issue stage (Person 1) to Reservation Stations (Person 2) and Load/Store Buffers (Person 4) via `hasFreeSlot(StationType)` and `dispatch(Instruction, int)`.

* **`BranchController.java`** — Shared interface connecting the Fetch/Queue stage (Person 1) to the 2-bit Branch Predictor and misprediction flush logic (Person 6).

### Front-End Engine (Parser & Instruction Queue)

* **`AssemblyParser.java`** — Two-pass MIPS64 assembly parser that strips comments, records labels in Pass 1, and validates/parses all instruction formats (ALU, immediate, load/store `offset(base)`, and branches) in Pass 2.

* **`InstructionQueueManager.java`** — Manages the Program Counter (PC), FIFO instruction prefetch queue, strict in-order issue with structural stall detection, deep-copy snapshots for **Step Back**, and `flushAndRedirect(int)` for branch mispredictions.

* **`IssueResult.java`** — Result object returned by `issueStep()` indicating whether the head instruction was issued, stalled due to a structural hazard, or if the queue was empty, along with a human-readable status message.

### GUI & Styling

* **`TomasuloApp.java`** — Main JavaFX application shell containing the top control bar (`Load .txt`, `Config`, `Tomasulo / In-Order` mode switcher, `Step Back`, `Next Cycle`, `Run/Pause`, `Reset`, live `PC` and `CYCLE` counters), the Instruction Queue panel, and modular docking cards for teammates' panels. *(Currently uses a temporary `mockDispatcher` until integration.)*

* **`InstructionQueuePanel.java`** — Dedicated JavaFX `TableView` component displaying the live FIFO Instruction Queue, highlighting the `HEAD` instruction and switching to a `STALLED` indicator during structural hazards.

* **`theme.css`** — Shared JavaFX stylesheet (warm beige & espresso-brown minimal theme) defining `.card`, `.card-title`, button styles, table styling, and status badges so all teammates' panels match seamlessly.

* **`JavaFXTest.java`** — Minimal standalone JavaFX window used to verify local Eclipse + JavaFX SDK setup. *(Can be removed before final submission.)*

### Test Files

* **`test_program.txt`** — Sample MIPS64 assembly program with comments, a loop label (`LOOP:`), integer/FP ALU ops, loads/stores, and a branch, designed to test parsing, FIFO prefetching, and structural stalls.

## Integration Note for Teammates (Persons 2–6)

* Build your engine classes against `Instruction`, `Opcode`, `StationType`, `ExecutionUnitDispatcher`, and `BranchController` so everything compiles cleanly on integration day.

* Wrap your JavaFX panels in a `VBox` using the `.card` and `.card-title` CSS classes from `theme.css` so they drop directly into the placeholder slots in `TomasuloApp.java`.