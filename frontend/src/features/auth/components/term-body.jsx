// 약관·처리방침 본문 (signup-terms.js의 body 블록: 문단, 번호 목록, 점 목록, 표)
// 가입 화면의 약관 펼침(sign-up-flow.jsx)과 처리방침 화면(privacy-page.jsx)이 같이 씁니다. (NSU-211·212)
// 문단의 lead가 있으면 굵게 앞에 붙임 (예: "다른 회원에게 보이는 정보: …")
export default function TermBody({ body, className = 'signup-term-body' }) {
  return (
    <div className={className}>
      {body.map((block, index) => {
        if (block.type === 'ol' || block.type === 'ul') {
          const List = block.type;
          return (
            <List key={index}>
              {block.items.map((item) => (
                <li key={item}>{item}</li>
              ))}
            </List>
          );
        }
        if (block.type === 'table') {
          return (
            <div
              key={index}
              className="signup-term-table"
            >
              <table>
                <thead>
                  <tr>
                    {block.head.map((cell) => (
                      <th
                        key={cell}
                        scope="col"
                      >
                        {cell}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {block.rows.map((row) => (
                    <tr key={row[0]}>
                      {row.map((cell, i) => (
                        <td key={i}>{cell}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          );
        }
        return (
          <p key={index}>
            {block.lead && <strong>{block.lead}: </strong>}
            {block.text}
          </p>
        );
      })}
    </div>
  );
}
