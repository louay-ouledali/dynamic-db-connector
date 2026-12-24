# The screens

The console has seven pages. Three of them are only for administrators.

| Page | Who | What you do there |
| --- | --- | --- |
| **Dashboard** | Everyone | See which databases are up, start the monitoring, choose the interval and the email that receives the alerts |
| **Connection Configuration** | Everyone | Add a database: engine, host, port, login, SSH tunnel if needed, and the path of its log file |
| **Insights** | Everyone | Read the Power BI dashboard |
| **SQL Explorer** | Everyone | Run a `SELECT`, page through the result, export it to CSV or JSON |
| **Database Transfer** | Administrators | Copy data from one database to another, even when the engines are different |
| **Error Management** | Administrators | Search the errors by text, date and topic, run the analysis, ask the assistant |
| **User Management** | Administrators | Add and remove accounts, choose their role, see their activity |

## Copy a table from one engine to another

1. Choose the source connection and write the `SELECT` that reads the data.
2. Choose the target connection and the name of the table.
3. Match the columns, or leave out the ones you don't need.
4. Check the `CREATE TABLE` statement, written with the types of the target engine.
5. Start the transfer. You can follow it, or cancel it, while it runs.

## Understand an error

1. Open **Error Management** and press **Run AI Analysis**. Similar errors are grouped into topics.
2. Filter by topic, by date or by text to find the lines you need.
3. Ask the assistant about one of them. It answers with the real names and addresses, but the LLM only saw placeholders.
