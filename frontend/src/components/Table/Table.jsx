import "./Table.css";

export function Table({
  columns,
  rows,
  rowKey = "id",
  caption,
  emptyContent = null,
}) {
  if (!rows || rows.length === 0) {
    return emptyContent;
  }

  return (
    <div className="nk-table-wrap">
      <table className="nk-table">
        {caption && <caption className="nk-sr-only">{caption}</caption>}
        <thead>
          <tr>
            {columns.map((col) => (
              <th
                key={col.key}
                scope="col"
                className={col.align === "right" ? "nk-table__align-right" : ""}
              >
                {col.header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((row, index) => {
            const key = typeof rowKey === "function" ? rowKey(row) : row[rowKey] ?? index;
            return (
              <tr key={key}>
                {columns.map((col) => (
                  <td
                    key={col.key}
                    className={col.align === "right" ? "nk-table__align-right" : ""}
                  >
                    {col.render ? col.render(row) : row[col.key]}
                  </td>
                ))}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
