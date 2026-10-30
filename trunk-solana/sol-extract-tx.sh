JSON_PARSED=${1}
TX=${2}

# Check if TX is provided
if [ -z "${TX}" ]; then
  echo "Usage: $0 <json_file> <tx_signature_or_index>"
  exit 1
fi

# If TX length is more than 8, treat it as transaction signature
# Otherwise treat it as an index
if [ ${#TX} -gt 8 ]; then
  # Transaction signature - find its index first, then extract with structure preserved
  INDEX=$(cat ${JSON_PARSED} | jq -r ".result.transactions | to_entries | map(select(.value | tostring | contains(\"${TX}\"))) | .[0].key")
  if [ -z "${INDEX}" ] || [ "${INDEX}" = "null" ]; then
    echo "Transaction ${TX} not found"
    exit 1
  fi
  cat ${JSON_PARSED} | jq -c ".result.transactions = [.result.transactions[${INDEX}]]"
else
  # Index - extract by position
  cat ${JSON_PARSED} | jq -c ".result.transactions = [.result.transactions[${TX}]]"
fi
