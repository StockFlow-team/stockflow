"""Create the two buckets that must exist before Terraform: its state and the web files.

  python bootstrap.py --environment qa

Academy denies reading the Object Lock configuration of a bucket, which Terraform needs to manage
one. Running the script again only repairs the protection of both buckets and never deletes anything.
"""
import argparse
import json

from common import connect, main, prefix, require, settings, web_bucket

PRIVATE = {"BlockPublicAcls": True, "IgnorePublicAcls": True, "BlockPublicPolicy": True, "RestrictPublicBuckets": True}


def state_bucket(config):
    return f"stockflow-tfstate-{config['account_id']}-{config['region']}"


def exists(client, bucket, account):
    try:
        client.head_bucket(Bucket=bucket, ExpectedBucketOwner=account)
        return True
    except client.exceptions.ClientError as error:
        code = error.response["Error"]["Code"]
        require(code in ("404", "NoSuchBucket"), f"{bucket} exists but this account cannot use it ({code}).")
        return False


def create(client, config, bucket):
    account = config["account_id"]
    if exists(client, bucket, account):
        print(f"{bucket} already exists")
    else:
        # us-east-1 is the default location and rejects its own name.
        location = {} if config["region"] == "us-east-1" else {
            "CreateBucketConfiguration": {"LocationConstraint": config["region"]}}
        client.create_bucket(Bucket=bucket, **location)
        client.get_waiter("bucket_exists").wait(Bucket=bucket)
        print(f"{bucket} created")
    owner = {"Bucket": bucket, "ExpectedBucketOwner": account}
    client.put_public_access_block(PublicAccessBlockConfiguration=PRIVATE, **owner)
    client.put_bucket_encryption(ServerSideEncryptionConfiguration={
        "Rules": [{"ApplyServerSideEncryptionByDefault": {"SSEAlgorithm": "AES256"}}]}, **owner)
    return owner


def run():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--environment", required=True, choices=["qa", "production"])
    config = settings(parser.parse_args().environment)
    client = connect(config).client("s3")

    state = create(client, config, state_bucket(config))
    # Each version of the state is a backup.
    client.put_bucket_versioning(VersioningConfiguration={"Status": "Enabled"}, **state)
    arn = f"arn:aws:s3:::{state['Bucket']}"
    client.put_bucket_policy(Policy=json.dumps({"Version": "2012-10-17", "Statement": [{
        "Sid": "DenyInsecureTransport", "Effect": "Deny", "Principal": "*", "Action": "s3:*",
        "Resource": [arn, f"{arn}/*"], "Condition": {"Bool": {"aws:SecureTransport": "false"}},
    }]}), **state)

    # Terraform writes the policy of this one, which names its private endpoint.
    create(client, config, web_bucket(config))
    print(f"The buckets of {prefix(config)} are private and encrypted. The state keeps every version.")


if __name__ == "__main__":
    main(run)
